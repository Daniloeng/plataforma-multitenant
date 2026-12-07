import json
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import registry  # noqa: E402

RAIZ = Path(__file__).resolve().parents[2]


class Broker(BaseHTTPRequestHandler):
    """Registry falso que responde como o Pulsar 4.0: incompatível é HTTP 500 com
    IncompatibleSchemaException (pagamentos); outro 500 é erro (tenant.alterado)."""

    recebidos: list = []

    def do_POST(self):
        corpo = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        Broker.recebidos.append((self.path, corpo))
        if "/pagamentos/" in self.path:
            motivo = {
                "reason": "\n --- An unexpected error occurred in the server ---\n\nMessage: "
                "Error during schema compatibility check with strategy FULL: "
                "org.apache.avro.SchemaValidationException: Unable to read schema: {...}\n"
                "org.apache.pulsar.broker.service.schema.exceptions.IncompatibleSchemaException"
            }
            dados = json.dumps(motivo).encode()
            self.send_response(500)
            self.send_header("Content-Length", str(len(dados)))
            self.end_headers()
            self.wfile.write(dados)
            return
        if "/tenants/" in self.path and "alterado" in self.path:
            self.send_response(500)
            self.end_headers()
            return
        resposta = {
            "compatibility": True,
            "schemaCompatibilityStrategy": "FULL",
        }
        dados = json.dumps(resposta).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(dados)))
        self.end_headers()
        self.wfile.write(dados)

    def log_message(self, *args):
        pass


class RegistryTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.servidor = HTTPServer(("127.0.0.1", 0), Broker)
        threading.Thread(target=cls.servidor.serve_forever, daemon=True).start()
        cls.admin = f"http://127.0.0.1:{cls.servidor.server_port}"

    @classmethod
    def tearDownClass(cls):
        cls.servidor.shutdown()

    def test_carrega_um_schema_por_evento_com_os_tipos_nomeados_embutidos(self):
        schemas = registry.carregar_schemas(RAIZ)
        eventos = {s["x-evento"] for s in schemas}
        self.assertIn("pedido.criado", eventos)
        self.assertNotIn(None, eventos)
        alterado = next(s for s in schemas if s["x-evento"] == "tenant.alterado")
        plano = next(c for c in alterado["fields"] if c["name"] == "plano")
        self.assertEqual(plano["type"]["type"], "enum")

    def test_tipo_nomeado_repetido_vira_referencia_depois_da_primeira_vez(self):
        enum = {"type": "enum", "name": "E", "namespace": "x", "symbols": ["A"]}
        registro = {
            "type": "record",
            "name": "R",
            "fields": [
                {"name": "a", "type": "x.E"},
                {"name": "b", "type": ["null", "x.E"]},
                {"name": "c", "type": {"type": "array", "items": "string"}},
            ],
        }
        resultado = registry.embutir(registro, {"x.E": enum}, set())
        self.assertEqual(resultado["fields"][0]["type"], enum)
        self.assertEqual(resultado["fields"][1]["type"], ["null", "x.E"])
        self.assertEqual(resultado["fields"][2]["type"], {"type": "array", "items": "string"})
        self.assertEqual(registry.embutir(3, {}, set()), 3)
        self.assertEqual(registry.nome_completo({"name": "a.B"}), "a.B")

    def test_caminho_do_topico(self):
        self.assertEqual(
            registry.caminho_do_topico("persistent://plataforma/pedidos/pedido.criado.v1"),
            "plataforma/pedidos/pedido.criado.v1",
        )
        with self.assertRaises(ValueError):
            registry.caminho_do_topico("plataforma/pedidos/x")

    def test_classifica_as_respostas_do_broker(self):
        Broker.recebidos.clear()
        resultados = {
            r["evento"]: r["situacao"]
            for r in (registry.conferir(self.admin, s) for s in registry.carregar_schemas(RAIZ))
        }
        self.assertEqual(resultados["pedido.criado"], "compativel")
        self.assertEqual(resultados["pagamento.aprovado"], "incompativel")
        self.assertEqual(resultados["tenant.alterado"], "erro")
        caminho, corpo = Broker.recebidos[0]
        self.assertTrue(caminho.startswith("/admin/v2/schemas/plataforma/"))
        self.assertEqual(corpo["type"], "AVRO")
        self.assertIn('"x-evento"', corpo["schema"])

    def test_broker_fora_do_ar_e_erro(self):
        schema = registry.carregar_schemas(RAIZ)[0]
        self.assertEqual(registry.conferir("http://127.0.0.1:9", schema)["situacao"], "erro")

    def test_main_falha_com_incompativel_e_passa_sem_ele(self):
        self.assertEqual(registry.main(["--admin", self.admin, "--raiz", str(RAIZ)]), 1)
        so_pedidos = RAIZ / "libs/contracts/src/main/avro/pedidos"
        self.assertTrue(so_pedidos.exists())
        original = registry.AVRO
        try:
            registry.AVRO = Path("libs/contracts/src/main/avro/pedidos")
            self.assertEqual(
                registry.main(["--admin", self.admin, "--raiz", str(RAIZ), "--resumo"]), 0
            )
            registry.AVRO = Path("nao-existe")
            self.assertEqual(registry.main(["--admin", self.admin, "--raiz", str(RAIZ)]), 1)
        finally:
            registry.AVRO = original

    def test_primeira_linha_do_erro_do_broker(self):
        motivo = json.dumps(
            {"reason": "\n --- An unexpected error occurred ---\n\nMessage: Error during check: X: Unable to read schema: {}"}
        )
        self.assertEqual(registry.primeira_linha(motivo), "Message: Error during check: X")
        self.assertEqual(registry.primeira_linha("texto puro"), "texto puro")
        self.assertEqual(registry.primeira_linha(""), "schema incompatível")

    def test_resumo_em_markdown(self):
        texto = registry.resumo_markdown(
            [{"evento": "a.b", "topico": "t", "situacao": "compativel", "detalhe": "FULL"}]
        )
        self.assertIn("| `a.b` | `t` | compativel | FULL |", texto)


if __name__ == "__main__":
    unittest.main()
