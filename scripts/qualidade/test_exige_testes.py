"""Testes da regra "código sem teste não entra": python3 -m unittest discover -s scripts/qualidade"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import exige_testes as e  # noqa: E402

JAVA_MAIN = "services/pedidos-service/src/main/java/br/dev/plataforma/pedidos/PedidoService.java"
JAVA_TESTE = "services/pedidos-service/src/test/java/br/dev/plataforma/pedidos/PedidoServiceTest.java"
OUTRO_TESTE = "services/catalogo-service/src/test/java/br/dev/plataforma/catalogo/ProdutoTest.java"


def criar(raiz: Path, caminho: str, conteudo: str = "x") -> str:
    arquivo = raiz / caminho
    arquivo.parent.mkdir(parents=True, exist_ok=True)
    arquivo.write_text(conteudo, encoding="utf-8")
    return caminho


class AreaTest(unittest.TestCase):
    def test_classifica_java_frontend_e_python(self):
        self.assertEqual(("services/pedidos-service", False), e.area_de(JAVA_MAIN))
        self.assertEqual(("services/pedidos-service", True), e.area_de(JAVA_TESTE))
        self.assertEqual(("frontend", False), e.area_de("frontend/src/pages/X.tsx"))
        self.assertEqual(("frontend", True), e.area_de("frontend/src/pages/X.test.tsx"))
        self.assertEqual(("scripts/qualidade", False), e.area_de("scripts/qualidade/a.py"))
        self.assertEqual(("scripts/qualidade", True), e.area_de("scripts/qualidade/test_a.py"))

    def test_ignora_o_que_nao_tem_regra(self):
        for arquivo in (
            "services/x/src/main/java/br/XApplication.java",
            "services/x/src/main/java/br/package-info.java",
            "frontend/src/vite-env.d.ts",
            "frontend/src/main.tsx",
            "frontend/src/mocks/browser.ts",
            "frontend/src/test/fixtures.ts",
            "frontend/src/index.css",
            "docs/qualidade/estrategia.json",
            "pom.xml",
        ):
            self.assertIsNone(e.area_de(arquivo), arquivo)


class VerificarTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.raiz = Path(self.dir.name)

    def tearDown(self):
        self.dir.cleanup()

    def test_producao_sem_teste_da_mesma_area_e_bloqueada(self):
        criar(self.raiz, JAVA_MAIN)
        criar(self.raiz, OUTRO_TESTE)
        problemas = e.verificar(self.raiz, [JAVA_MAIN, OUTRO_TESTE], [])
        self.assertEqual(
            [
                "services/pedidos-service: mudou código de produção sem mudar nenhum teste"
                f" ({JAVA_MAIN})"
            ],
            problemas,
        )

    def test_producao_com_teste_da_mesma_area_passa(self):
        criar(self.raiz, JAVA_MAIN)
        criar(self.raiz, JAVA_TESTE)
        self.assertEqual([], e.verificar(self.raiz, [JAVA_MAIN], [JAVA_TESTE]))

    def test_comentario_sem_teste_libera_o_arquivo(self):
        criar(self.raiz, JAVA_MAIN, "// sem-teste: só fiação do Spring\nclass PedidoService {}")
        self.assertEqual([], e.verificar(self.raiz, [JAVA_MAIN], []))
        criar(self.raiz, "scripts/x/a.py", "# sem-teste: script descartável\n")
        self.assertEqual([], e.verificar(self.raiz, ["scripts/x/a.py"], []))

    def test_marca_fora_do_cabecalho_nao_vale(self):
        corpo = "class PedidoService {\n" + "  int x;\n" * 20 + "  // sem-teste: comentário solto\n}"
        criar(self.raiz, JAVA_MAIN, corpo)
        self.assertEqual(1, len(e.verificar(self.raiz, [JAVA_MAIN], [])))

    def test_comentario_sem_motivo_nao_vale(self):
        criar(self.raiz, JAVA_MAIN, "// sem-teste:\nclass PedidoService {}")
        self.assertEqual(1, len(e.verificar(self.raiz, [JAVA_MAIN], [])))

    def test_arquivo_apagado_ou_que_nao_e_codigo_nao_conta(self):
        criar(self.raiz, "README.md")
        self.assertEqual([], e.verificar(self.raiz, [JAVA_MAIN, "README.md"], []))

    def test_frontend_novo_precisa_ser_importado_por_teste_mesmo_que_indiretamente(self):
        criar(self.raiz, "frontend/src/pages/P.tsx", "import { C } from '../components/C';")
        criar(self.raiz, "frontend/src/components/C.tsx", "export const C = 1;")
        criar(self.raiz, "frontend/src/components/Solto.tsx", "export const S = 1;")
        criar(self.raiz, "frontend/src/utils/index.ts", "export const u = 1;")
        criar(
            self.raiz,
            "frontend/src/pages/P.test.tsx",
            "import { P } from './P';\nimport { u } from '../utils';",
        )
        novos = [
            "frontend/src/components/C.tsx",
            "frontend/src/components/Solto.tsx",
            "frontend/src/utils/index.ts",
            "frontend/src/pages/P.test.tsx",
        ]
        self.assertEqual(
            [
                "frontend/src/components/Solto.tsx: arquivo novo que nenhum teste importa"
                " (nem indiretamente)"
            ],
            e.verificar(self.raiz, [], novos),
        )


class MainTest(unittest.TestCase):
    def git(self, *args):
        subprocess.run(["git", *args], cwd=self.raiz, check=True, capture_output=True)

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.raiz = Path(self.dir.name)
        self.git("init", "-q", "-b", "main")
        self.git("config", "user.email", "teste@exemplo.invalid")
        self.git("config", "user.name", "Teste")
        criar(self.raiz, "scripts/x/a.py", "def f(): return 1\n")
        criar(self.raiz, "scripts/x/test_a.py", "import a\n")
        self.git("add", ".")
        self.git("commit", "-qm", "inicial")

    def tearDown(self):
        self.dir.cleanup()

    def test_staged_bloqueia_e_libera_quando_o_teste_entra(self):
        criar(self.raiz, "scripts/x/a.py", "def f(): return 2\n")
        self.git("add", "scripts/x/a.py")
        self.assertEqual(1, e.main(["--staged", "--raiz", str(self.raiz)]))
        criar(self.raiz, "scripts/x/test_a.py", "import a\nassert a.f() == 2\n")
        self.assertEqual(1, e.main(["--staged", "--raiz", str(self.raiz)]))
        self.assertEqual(0, e.main(["--staged", "--todos", "--raiz", str(self.raiz)]))

    def test_base_olha_o_pr_inteiro(self):
        self.git("checkout", "-qb", "pr")
        criar(self.raiz, "scripts/x/b.py", "def g(): return 1\n")
        self.git("add", ".")
        self.git("commit", "-qm", "b sem teste")
        self.assertEqual(1, e.main(["--base", "main", "--raiz", str(self.raiz)]))
        criar(self.raiz, "scripts/x/test_b.py", "import b\n")
        self.git("add", ".")
        self.git("commit", "-qm", "teste de b")
        self.assertEqual(0, e.main(["--base", "main", "--raiz", str(self.raiz)]))


class ComandosGitTest(unittest.TestCase):
    def test_acha_os_git_reais_e_ignora_texto_entre_aspas(self):
        self.assertEqual(
            [("add", ["-A"]), ("commit", ["-m", "docs: explica git add && git commit"])],
            e.comandos_git('git add -A && git commit -m "docs: explica git add && git commit"'),
        )
        self.assertEqual(
            [("commit", ["-am", "x"])], e.comandos_git("cd a; git -C services/x commit -am x")
        )
        self.assertEqual([], e.comandos_git("echo git commit"))
        self.assertEqual([], e.comandos_git("git commit -m 'aspas abertas"))


class HookTest(unittest.TestCase):
    """O hook do Claude Code: só olha git commit e devolve 2 para bloquear."""

    HOOK = Path(__file__).resolve().parents[2] / ".claude/hooks/exige-testes.sh"

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.raiz = Path(self.dir.name)
        for args in (
            ["init", "-q"],
            ["config", "user.email", "t@exemplo.invalid"],
            ["config", "user.name", "T"],
        ):
            subprocess.run(["git", *args], cwd=self.raiz, check=True)
        # O hook chama o script pelo caminho relativo à raiz do projeto.
        script = Path(__file__).resolve().parent / "exige_testes.py"
        criar(self.raiz, "scripts/qualidade/exige_testes.py", script.read_text(encoding="utf-8"))
        for args in (["add", "."], ["commit", "-qm", "script"]):
            subprocess.run(["git", *args], cwd=self.raiz, check=True)
        criar(self.raiz, "scripts/x/a.py", "def f(): return 1\n")

    def tearDown(self):
        self.dir.cleanup()

    def rodar(self, comando: str) -> subprocess.CompletedProcess:
        entrada = '{"tool_name":"Bash","tool_input":{"command":%s}}' % (
            __import__("json").dumps(comando)
        )
        return subprocess.run(
            ["bash", str(self.HOOK)],
            input=entrada,
            text=True,
            capture_output=True,
            env={"PATH": "/usr/bin:/bin:/usr/local/bin", "CLAUDE_PROJECT_DIR": str(self.raiz)},
        )

    def test_bloqueia_commit_de_codigo_sem_teste(self):
        subprocess.run(["git", "add", "scripts/x/a.py"], cwd=self.raiz, check=True)
        r = self.rodar("git commit -m 'feat: a'")
        self.assertEqual(2, r.returncode)
        self.assertIn("scripts/x: mudou código de produção sem mudar nenhum teste", r.stderr)

    def test_git_add_e_commit_na_mesma_linha_tambem_e_conferido(self):
        r = self.rodar("git add -A && git commit -m 'feat: a'")
        self.assertEqual(2, r.returncode)
        criar(self.raiz, "scripts/x/test_a.py", "import a\n")
        self.assertEqual(0, self.rodar("git add -A && git commit -m 'feat: a'").returncode)

    def test_git_add_so_do_caminho_citado(self):
        criar(self.raiz, "scripts/y/b.py", "def g(): return 1\n")
        criar(self.raiz, "scripts/y/test_b.py", "import b\n")
        # O a.py sem teste está fora do add: não conta, e o test_b.py de outra pasta também não.
        self.assertEqual(0, self.rodar("git add scripts/y && git commit -m 'feat: b'").returncode)
        r = self.rodar("git add scripts/x/a.py && git commit -m 'feat: a'")
        self.assertEqual(2, r.returncode)
        self.assertIn("scripts/x", r.stderr)

    def test_mensagem_que_cita_git_add_nao_muda_o_que_e_conferido(self):
        criar(self.raiz, "scripts/y/test_b.py", "import b\n")
        subprocess.run(["git", "add", "scripts/y"], cwd=self.raiz, check=True)
        r = self.rodar('git commit -m "test: b (sem git add de scripts/x)"')
        self.assertEqual(0, r.returncode, r.stderr)

    def test_git_com_menos_c_tambem_e_conferido(self):
        subprocess.run(["git", "add", "scripts/x/a.py"], cwd=self.raiz, check=True)
        self.assertEqual(2, self.rodar(f"git -C {self.raiz} commit -m x").returncode)

    def test_outros_comandos_passam(self):
        subprocess.run(["git", "add", "scripts/x/a.py"], cwd=self.raiz, check=True)
        for comando in ("git status", "ls", "echo git commit", "git log --oneline"):
            r = self.rodar(comando)
            self.assertEqual(0, r.returncode, comando)


if __name__ == "__main__":
    unittest.main()
