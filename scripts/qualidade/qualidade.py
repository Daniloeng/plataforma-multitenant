#!/usr/bin/env python3
"""Inventário de testes e validação da estratégia de testes (Dia 12).

Uso, a partir da raiz do repositório:

    python3 scripts/qualidade/qualidade.py           # regrava docs/qualidade/inventario-testes.json
    python3 scripts/qualidade/qualidade.py --check   # falha se o inventário estiver desatualizado
                                                     # ou se a estratégia tiver erro

O inventário classifica cada teste num nível da pirâmide, pelo que o teste usa, não pelo nome:

- contrato:    módulo libs/contracts ou classe com Contrato/Contract/Compatibility/Pact no nome;
               no frontend, os pacts (*.pact.test.ts) e a conferência dos mocks contra eles
- integracao:  sobe infraestrutura real (Testcontainers)
- componente:  sobe o Spring ou fatia web (SpringBootTest, WebMvcTest, MockMvc, WebTestClient);
               no frontend, teste que renderiza tela (render)
- unitario:    o resto
- e2e:         passos dos jobs compose e kubernetes do CI que conferem a plataforma inteira de pé
               (sem os de preparo e diagnóstico)

A validação confere a estratégia (docs/qualidade/estrategia.json): ids únicos, notas de 1 a 3 e,
para cada risco, que todo teste citado como mitigação existe no repositório (rastreabilidade).

Só biblioteca padrão: roda no CI sem instalar nada.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

NIVEIS = ("unitario", "componente", "integracao", "contrato", "e2e")
INVENTARIO = Path("docs/qualidade/inventario-testes.json")
ESTRATEGIA = Path("docs/qualidade/estrategia.json")
CI = Path(".github/workflows/ci.yml")
JOBS_E2E = ("compose", "kubernetes")
# Passos que só preparam o ambiente ou conferem arquivos: não são cenários de ponta a ponta.
PREPARO = re.compile(r"^(Subir|Construir|Carregar|Instalar|Cópias|Lint)|port-forward")

JAVA_TESTE = re.compile(r"@(Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b")
JAVA_INTEGRACAO = re.compile(r"@Testcontainers\b|@Container\b")
JAVA_COMPONENTE = re.compile(
    r"@SpringBootTest\b|@WebMvcTest\b|@WebFluxTest\b|@DataMongoTest\b|\bMockMvc\w*|\bWebTestClient\b"
)
CONTRATO_NOME = re.compile(r"Contrato|Contract|Compatibility|Pact")
# Frontend: o consumidor grava os pacts (*.pact.test.ts) e os mocks do modo demo são conferidos
# contra eles (mocksSeguemOsPacts.test.ts).
TS_CONTRATO = re.compile(r"\.pact\.test\.tsx?$|SeguemOsPacts\.test\.tsx?$")
# it( / test( / it.each( (o .each pode quebrar a tabela em várias linhas: conta pelo começo).
TS_TESTE = re.compile(
    r"^\s*(?:it|test)(?:\.(?:skip|only|concurrent|todo|fails))*(?:\.each\b|\()", re.MULTILINE
)
# Só render( de tela: renderHook testa um hook sem tela e fica como unitário.
TS_COMPONENTE = re.compile(r"\brender\(")


def classificar_java(caminho: str, fonte: str) -> str:
    """Nível de uma classe de teste Java."""
    nome = Path(caminho).stem
    if caminho.startswith("libs/contracts/") or CONTRATO_NOME.search(nome):
        return "contrato"
    if JAVA_INTEGRACAO.search(fonte):
        return "integracao"
    if JAVA_COMPONENTE.search(fonte):
        return "componente"
    return "unitario"


def contar_java(fonte: str) -> int:
    return len(JAVA_TESTE.findall(fonte))


def classificar_ts(fonte: str, caminho: str = "") -> str:
    if TS_CONTRATO.search(caminho):
        return "contrato"
    return "componente" if TS_COMPONENTE.search(fonte) else "unitario"


def contar_ts(fonte: str) -> int:
    return len(TS_TESTE.findall(fonte))


def modulo_java(caminho: str) -> str:
    partes = caminho.split("/")
    return "/".join(partes[:2])


def passos_e2e(ci_yml: str) -> list[dict]:
    """Passos com nome dos jobs que sobem a plataforma inteira, sem os de diagnóstico.

    Leitura por linhas (sem PyYAML): jobs com 2 espaços, passos com "      - name:".
    """
    jobs: list[dict] = []
    job: dict | None = None
    passo: dict | None = None
    em_jobs = False
    for linha in ci_yml.splitlines():
        if linha.startswith("jobs:"):
            em_jobs = True
            continue
        if not em_jobs:
            continue
        cab_job = re.match(r"^  ([\w-]+):\s*$", linha)
        if cab_job:
            job = {"job": cab_job.group(1), "passos": []} if cab_job.group(1) in JOBS_E2E else None
            if job:
                jobs.append(job)
            passo = None
            continue
        if job is None:
            continue
        novo = re.match(r"^      - (name|uses|run|if):\s*(.*)$", linha)
        if novo:
            passo = {"nome": None, "diagnostico": False}
            job["passos"].append(passo)
            if novo.group(1) == "name":
                passo["nome"] = novo.group(2).strip()
            elif novo.group(1) == "if":
                passo["diagnostico"] = "failure()" in novo.group(2) or "always()" in novo.group(2)
            continue
        campo = re.match(r"^        (name|if):\s*(.*)$", linha)
        if campo and passo is not None:
            if campo.group(1) == "name":
                passo["nome"] = campo.group(2).strip()
            elif "failure()" in campo.group(2) or "always()" in campo.group(2):
                passo["diagnostico"] = True
    return [
        {
            "job": j["job"],
            "passos": [
                p["nome"]
                for p in j["passos"]
                if p["nome"] and not p["diagnostico"] and not PREPARO.search(p["nome"])
            ],
        }
        for j in jobs
    ]


def inventariar(raiz: Path) -> dict:
    """Inventário determinístico (sem data), para o --check comparar com o arquivo salvo."""
    modulos: dict[str, dict[str, int]] = {}
    arquivos: dict[str, list[dict]] = {n: [] for n in NIVEIS}

    def somar(modulo: str, nivel: str, caminho: str, quantidade: int) -> None:
        if quantidade == 0:
            return
        m = modulos.setdefault(modulo, {n: 0 for n in NIVEIS if n != "e2e"})
        m[nivel] += quantidade
        arquivos[nivel].append({"arquivo": caminho, "testes": quantidade})

    for f in sorted(raiz.glob("*/*/src/test/java/**/*.java")):
        caminho = f.relative_to(raiz).as_posix()
        if not caminho.startswith(("libs/", "services/")):
            continue
        fonte = f.read_text(encoding="utf-8")
        somar(modulo_java(caminho), classificar_java(caminho, fonte), caminho, contar_java(fonte))

    for f in sorted((raiz / "frontend/src").glob("**/*.test.ts*")):
        caminho = f.relative_to(raiz).as_posix()
        fonte = f.read_text(encoding="utf-8")
        somar("frontend", classificar_ts(fonte, caminho), caminho, contar_ts(fonte))

    ci = raiz / CI
    e2e = passos_e2e(ci.read_text(encoding="utf-8")) if ci.exists() else []
    for j in e2e:
        for p in j["passos"]:
            arquivos["e2e"].append({"arquivo": f"{CI.as_posix()}#{j['job']}", "testes": 1, "passo": p})

    niveis = {n: sum(a["testes"] for a in arquivos[n]) for n in NIVEIS}
    return {
        "descricao": "Gerado por scripts/qualidade/qualidade.py; não edite à mão.",
        "total": sum(niveis.values()),
        "niveis": niveis,
        "modulos": [{"modulo": m, **v} for m, v in sorted(modulos.items())],
        "e2e": e2e,
        "arquivos": arquivos,
    }


def referencia_existe(caminho: str, fonte: str, ref: str) -> bool:
    """O teste citado existe de verdade, e não só como trecho de comentário ou de outro nome:

    - Java: método anotado com @Test (ou ParameterizedTest, RepeatedTest, TestFactory, TestTemplate);
    - workflow: passo cujo nome é a referência inteira, ou ela seguida de " (detalhe)";
    - frontend: it/test cujo título é a referência inteira.
    """
    r = re.escape(ref)
    if caminho.endswith(".java"):
        padrao = (
            r"@(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b(?:\([^)]*\))?\s*"
            r"(?:@[\w.]+(?:\([^)]*\))?\s*)*(?:(?:public|protected)\s+)?[\w<>?,\s]*?\b"
            rf"{r}\s*\("
        )
        return re.search(padrao, fonte) is not None
    if caminho.endswith((".yml", ".yaml")):
        padrao = rf"^(?:      - |        )name:\s*{r}(?:\s+\(.*\))?\s*$"
        return re.search(padrao, fonte, re.MULTILINE) is not None
    padrao = r"\b(?:it|test)(?:\.\w+)*\(\s*([\'\"`])" + r + r"\1"
    return re.search(padrao, fonte) is not None


def nota_valida(v: object) -> bool:
    # bool é subclasse de int em Python: True passaria como 1. O frontend recusa; aqui também.
    return type(v) is int and v in (1, 2, 3)


def validar_estrategia(estrategia: dict, raiz: Path) -> list[str]:
    """Erros da estratégia; lista vazia quando está tudo certo."""
    erros: list[str] = []
    riscos = estrategia.get("riscos")
    if not isinstance(riscos, list) or not riscos:
        return ["estrategia.json: 'riscos' precisa ser uma lista não vazia"]
    dias = {e.get("dia") for e in estrategia.get("cronograma", []) if isinstance(e, dict)}
    vistos: set[str] = set()
    for r in riscos:
        if not isinstance(r, dict):
            erros.append(f"risco ignorado: esperava um objeto, veio {r!r}")
            continue
        rid = r.get("id", "?")
        if not re.fullmatch(r"R\d{2}", str(rid)):
            erros.append(f"{rid}: id deve ter o formato R01")
        if rid in vistos:
            erros.append(f"{rid}: id repetido")
        vistos.add(rid)
        for campo in ("titulo", "area", "causa", "mitigacao"):
            if not str(r.get(campo, "")).strip():
                erros.append(f"{rid}: campo '{campo}' vazio")
        for campo in ("probabilidade", "impacto"):
            if not nota_valida(r.get(campo)):
                erros.append(f"{rid}: '{campo}' deve ser 1, 2 ou 3")
        testes = r.get("testes", [])
        if not isinstance(testes, list) or not all(isinstance(t, str) for t in testes):
            erros.append(f"{rid}: 'testes' deve ser uma lista de textos")
            testes = []
        if not testes and not r.get("lacuna"):
            erros.append(f"{rid}: sem teste e sem lacuna declarada")
        for t in testes:
            caminho, _, metodo = t.partition("#")
            arquivo = raiz / caminho
            if not arquivo.is_file():
                erros.append(f"{rid}: teste citado não existe: {t}")
            elif metodo and not referencia_existe(caminho, arquivo.read_text(encoding="utf-8"), metodo):
                erros.append(f"{rid}: '{metodo}' não está em {caminho}")
        if r.get("lacuna") and not isinstance(r.get("dia"), int):
            erros.append(f"{rid}: lacuna sem o dia em que será tratada")
        elif r.get("lacuna") and dias and r["dia"] not in dias:
            erros.append(f"{rid}: dia {r['dia']} não está no cronograma")
        for nivel in r.get("niveis", []):
            if nivel not in NIVEIS:
                erros.append(f"{rid}: nível desconhecido '{nivel}'")

    ids_criterios: set[str] = set()
    for c in estrategia.get("criterios", []):
        if not isinstance(c, dict):
            erros.append(f"critério ignorado: esperava um objeto, veio {c!r}")
            continue
        cid = c.get("id", "?")
        if cid in ids_criterios:
            erros.append(f"{cid}: id de critério repetido")
        ids_criterios.add(cid)
        if c.get("situacao") not in ("atendido", "parcial", "pendente"):
            erros.append(f"{cid}: situação deve ser atendido, parcial ou pendente")
        for rid in c.get("riscos", []):
            if rid not in vistos:
                erros.append(f"{cid}: risco desconhecido {rid}")
    return erros


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--check", action="store_true", help="só confere, sem gravar")
    parser.add_argument("--raiz", type=Path, default=Path.cwd())
    args = parser.parse_args(argv)
    raiz: Path = args.raiz

    estrategia = json.loads((raiz / ESTRATEGIA).read_text(encoding="utf-8"))
    erros = validar_estrategia(estrategia, raiz)
    for e in erros:
        print(f"ERRO {e}", file=sys.stderr)

    novo = json.dumps(inventariar(raiz), ensure_ascii=False, indent=2) + "\n"
    destino = raiz / INVENTARIO
    atual = destino.read_text(encoding="utf-8") if destino.exists() else ""
    if args.check:
        if atual != novo:
            print(
                f"ERRO {INVENTARIO} desatualizado: rode python3 scripts/qualidade/qualidade.py",
                file=sys.stderr,
            )
            erros.append("inventário desatualizado")
    elif atual != novo:
        destino.write_text(novo, encoding="utf-8")
        print(f"{INVENTARIO} atualizado")

    inv = json.loads(novo)
    print(f"{inv['total']} testes: " + ", ".join(f"{n} {q}" for n, q in inv["niveis"].items()))
    return 1 if erros else 0


if __name__ == "__main__":
    sys.exit(main())
