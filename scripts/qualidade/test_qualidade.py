"""Testes do inventário e da validação da estratégia: python3 -m unittest discover scripts/qualidade"""

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import qualidade as q  # noqa: E402

CI = """\
name: CI
jobs:
  backend:
    steps:
      - name: Não conta
        run: mvn verify
  compose:
    steps:
      - uses: actions/checkout@v4
      - name: Subir tudo
        run: docker compose up
      - name: Instalar a plataforma
        run: helm install
      - name: Conferir status
        run: curl -f localhost
      - name: Logs em caso de falha
        if: failure()
        run: docker compose logs
  kubernetes:
    steps:
      - if: always()
        name: Diagnóstico
        run: kubectl get all
      - name: helm test
        run: helm test
"""


def criar(raiz: Path, caminho: str, conteudo: str) -> None:
    arquivo = raiz / caminho
    arquivo.parent.mkdir(parents=True, exist_ok=True)
    arquivo.write_text(conteudo, encoding="utf-8")


def risco(**campos):
    base = {
        "id": "R01",
        "titulo": "t",
        "area": "a",
        "causa": "c",
        "mitigacao": "m",
        "probabilidade": 2,
        "impacto": 3,
        "testes": ["x/ATest.java#fazAlgo"],
    }
    base.update(campos)
    return base


class ClassificacaoTest(unittest.TestCase):
    def test_contrato_vem_do_modulo_ou_do_nome(self):
        self.assertEqual("contrato", q.classificar_java("libs/contracts/src/test/java/A.java", ""))
        self.assertEqual("contrato", q.classificar_java("services/s/src/test/java/ContratoXTest.java", ""))
        self.assertEqual("contrato", q.classificar_java("services/s/src/test/java/FrontendPactTest.java", "MockMvc"))
        self.assertEqual("contrato", q.classificar_ts("render(", "frontend/src/contratos/a.pact.test.ts"))
        self.assertEqual("contrato", q.classificar_ts("", "frontend/src/contratos/mocksSeguemOsPacts.test.ts"))
        self.assertEqual("unitario", q.classificar_ts("", "frontend/src/contratos/conferePact.test.ts"))

    def test_testcontainers_e_integracao_mesmo_com_spring(self):
        fonte = "@Testcontainers @SpringBootTest class AIT {}"
        self.assertEqual("integracao", q.classificar_java("services/s/src/test/java/AIT.java", fonte))

    def test_spring_sem_container_e_componente_e_o_resto_unitario(self):
        self.assertEqual("componente", q.classificar_java("s/x/A.java", "MockMvc mvc;"))
        self.assertEqual("unitario", q.classificar_java("s/x/A.java", "class A {}"))

    def test_conta_anotacoes_de_teste_java(self):
        fonte = "@Test void a(){}\n@ParameterizedTest void b(){}\n@TestFactory c(){}\n@Tested"
        self.assertEqual(3, q.contar_java(fonte))
        # A verificação de um pact é um @TestTemplate (uma execução por interação).
        self.assertEqual(1, q.contar_java("@TestTemplate\n@ExtendWith(X.class)\nvoid verifica(C c) {}"))

    def test_conta_it_test_e_each_no_frontend(self):
        fonte = (
            "describe('x', () => {\n  it('a', f);\n  test('b', f);\n  it.each([1, 2])('c', f);\n"
            "  it.skip('d', f);\n  test.only('e', f);\n  const items = 1;\n});"
        )
        self.assertEqual(5, q.contar_ts(fonte))
        multilinha = "it.each([\n  ['a', 1],\n  ['b', 2],\n])('%s', f);\nexpect(x).toBe(1);"
        self.assertEqual(1, q.contar_ts(multilinha))
        self.assertEqual("componente", q.classificar_ts("render(<A />)"))
        self.assertEqual("unitario", q.classificar_ts("renderHook(() => useX())"))
        self.assertEqual("unitario", q.classificar_ts("expect(soma(1, 2)).toBe(3)"))


class E2eTest(unittest.TestCase):
    def test_so_passos_que_conferem_dos_jobs_de_ponta_a_ponta(self):
        self.assertEqual(
            [
                {"job": "compose", "passos": ["Conferir status"]},
                {"job": "kubernetes", "passos": ["helm test"]},
            ],
            q.passos_e2e(CI),
        )


class InventarioTest(unittest.TestCase):
    def test_soma_por_nivel_e_por_modulo_e_ignora_arquivo_sem_teste(self):
        with tempfile.TemporaryDirectory() as d:
            raiz = Path(d)
            criar(raiz, "services/s/src/test/java/ATest.java", "@Test a\n@Test b")
            criar(raiz, "services/s/src/test/java/BIT.java", "@Testcontainers\n@Test a")
            criar(raiz, "services/s/src/test/java/Fixture.java", "class Fixture {}")
            criar(raiz, "frontend/src/a.test.tsx", "it('x', () => render(<A />));")
            criar(raiz, ".github/workflows/ci.yml", CI)
            inv = q.inventariar(raiz)
        self.assertEqual(
            {"unitario": 2, "componente": 1, "integracao": 1, "contrato": 0, "e2e": 2}, inv["niveis"]
        )
        self.assertEqual(6, inv["total"])
        self.assertEqual(["frontend", "services/s"], [m["modulo"] for m in inv["modulos"]])
        self.assertNotIn("Fixture", json.dumps(inv))


class ValidacaoTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.raiz = Path(self.dir.name)
        criar(self.raiz, "x/ATest.java", "@Test\nvoid fazAlgo() {}")

    def tearDown(self):
        self.dir.cleanup()

    def erros(self, riscos, criterios=None):
        return q.validar_estrategia({"riscos": riscos, "criterios": criterios or []}, self.raiz)

    def test_estrategia_valida_nao_tem_erro(self):
        self.assertEqual([], self.erros([risco()]))

    def test_teste_citado_precisa_existir_com_o_metodo(self):
        erros = self.erros([risco(testes=["x/Nao.java", "x/ATest.java#outroMetodo"])])
        self.assertEqual(
            ["R01: teste citado não existe: x/Nao.java", "R01: 'outroMetodo' não está em x/ATest.java"],
            erros,
        )

    def test_referencia_java_precisa_ser_metodo_de_teste(self):
        java = (
            "// fazAlgo é chamado\nvoid fazAlgoMaior() {}\nvoid ajudante() {}\n"
            "@Test void fazOutro () {}\n"
            "@ParameterizedTest\n@ValueSource(strings = {\"a\"})\nvoid comParametro(String s) {}\n"
            "@TestFactory\nStream<DynamicTest> fabrica() {}\n"
            "@TestTemplate\n@ExtendWith(Provider.class)\nvoid verificaInteracao(Context c) {}"
        )
        self.assertFalse(q.referencia_existe("A.java", java, "fazAlgo"))
        self.assertFalse(q.referencia_existe("A.java", java, "ajudante"))
        for metodo in ("fazOutro", "comParametro", "fabrica", "verificaInteracao"):
            self.assertTrue(q.referencia_existe("A.java", java, metodo), metodo)

    def test_referencia_do_ci_e_o_nome_inteiro_do_passo(self):
        ci = (
            "  job:\n    name: Pedidos\n    steps:\n"
            "      - name: Saga de pagamento (aprova)\n        run: echo Saga\n"
            "      - if: failure()\n        name: Logs\n"
            "      - uses: x\n        with:\n          name: Pedidos"
        )
        self.assertTrue(q.referencia_existe("ci.yml", ci, "Saga de pagamento"))
        self.assertTrue(q.referencia_existe("ci.yml", ci, "Saga de pagamento (aprova)"))
        self.assertTrue(q.referencia_existe("ci.yml", ci, "Logs"))
        self.assertFalse(q.referencia_existe("ci.yml", ci, "Saga"))
        self.assertFalse(q.referencia_existe("ci.yml", ci, "Pedidos"))

    def test_referencia_do_frontend_e_o_titulo_do_teste(self):
        ts = "// mostra o total\nit('mostra o total geral', f);\ntest.skip(\"lista\", f);"
        self.assertFalse(q.referencia_existe("a.test.ts", ts, "mostra o total"))
        self.assertTrue(q.referencia_existe("a.test.ts", ts, "mostra o total geral"))
        self.assertTrue(q.referencia_existe("a.test.ts", ts, "lista"))

    def test_entradas_malformadas_viram_erro_e_nao_excecao(self):
        erros = self.erros(["texto", risco(testes="x/ATest.java", probabilidade=True)], ["c"])
        self.assertEqual(
            [
                "risco ignorado: esperava um objeto, veio 'texto'",
                "R01: 'probabilidade' deve ser 1, 2 ou 3",
                "R01: 'testes' deve ser uma lista de textos",
                "R01: sem teste e sem lacuna declarada",
                "critério ignorado: esperava um objeto, veio 'c'",
            ],
            erros,
        )

    def test_dia_da_lacuna_precisa_estar_no_cronograma(self):
        estrategia = {
            "riscos": [risco(lacuna="falta", dia=99)],
            "cronograma": [{"dia": 13, "tema": "t", "entrega": "e"}],
        }
        self.assertEqual(
            ["R01: dia 99 não está no cronograma"], q.validar_estrategia(estrategia, self.raiz)
        )

    def test_risco_sem_teste_precisa_de_lacuna_com_dia(self):
        self.assertIn("R01: sem teste e sem lacuna declarada", self.erros([risco(testes=[])]))
        self.assertIn(
            "R01: lacuna sem o dia em que será tratada", self.erros([risco(testes=[], lacuna="falta")])
        )

    def test_id_formato_repetido_notas_e_campos(self):
        erros = self.erros([risco(id="X"), risco(id="X", impacto=4, causa=" ", niveis=["fumaça"])])
        self.assertIn("X: id deve ter o formato R01", erros)
        self.assertIn("X: id repetido", erros)
        self.assertIn("X: 'impacto' deve ser 1, 2 ou 3", erros)
        self.assertIn("X: campo 'causa' vazio", erros)
        self.assertIn("X: nível desconhecido 'fumaça'", erros)

    def test_criterio_com_situacao_e_risco_conhecidos(self):
        criterios = [
            {"id": "C01", "situacao": "talvez", "riscos": ["R99"]},
            {"id": "C01", "situacao": "atendido", "riscos": []},
        ]
        erros = self.erros([risco()], criterios)
        self.assertEqual(
            [
                "C01: situação deve ser atendido, parcial ou pendente",
                "C01: risco desconhecido R99",
                "C01: id de critério repetido",
            ],
            erros,
        )

    def test_sem_riscos_e_erro(self):
        self.assertEqual(
            ["estrategia.json: 'riscos' precisa ser uma lista não vazia"],
            q.validar_estrategia({}, self.raiz),
        )


class MainTest(unittest.TestCase):
    def test_grava_e_depois_o_check_passa_e_falha_quando_muda(self):
        with tempfile.TemporaryDirectory() as d:
            raiz = Path(d)
            criar(raiz, "x/ATest.java", "@Test void fazAlgo() {}")
            criar(raiz, "docs/qualidade/estrategia.json", json.dumps({"riscos": [risco()]}))
            self.assertEqual(0, q.main(["--raiz", d]))
            self.assertEqual(0, q.main(["--raiz", d, "--check"]))
            criar(raiz, "services/s/src/test/java/NovoTest.java", "@Test a")
            self.assertEqual(1, q.main(["--raiz", d, "--check"]))


if __name__ == "__main__":
    unittest.main()
