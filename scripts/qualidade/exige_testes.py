#!/usr/bin/env python3
"""Código sem teste não entra (Dia 13).

Regra: um conjunto de mudanças (commit ou PR) que altera código de produção de uma área precisa
alterar ou criar testes da mesma área. As áreas são:

- cada módulo Java (<módulo>/src/main/java → <módulo>/src/test);
- o frontend (frontend/src/**/*.ts[x] → algum *.test.ts[x]);
- cada pasta de scripts Python (scripts/x/*.py → scripts/x/test_*.py).

Além disso, arquivo de frontend NOVO precisa ser importado por um teste, direta ou indiretamente
(senão é código que nenhum teste executa).

Ficam de fora o que não tem regra para testar (classes *Application, package-info, tipos .d.ts,
main.tsx, mocks do navegador) e o arquivo com um comentário `sem-teste: <motivo>` no cabeçalho
(primeiras 15 linhas): a exceção fica explícita no código e aparece na revisão.

Uso:
    python3 scripts/qualidade/exige_testes.py --staged            # o próximo commit
    python3 scripts/qualidade/exige_testes.py --base origin/main  # o PR inteiro (CI)
    python3 scripts/qualidade/exige_testes.py --novos x.tsx a.ts  # arquivos escolhidos
    python3 scripts/qualidade/exige_testes.py --hook < entrada.json  # hook do Claude Code

Sai com 1 e explica quando falta teste. O hook PreToolUse do Claude Code
(.claude/hooks/exige-testes.sh) usa o --staged para bloquear o git commit.
"""

from __future__ import annotations

import argparse
import json
import re
import shlex
import subprocess
import sys
from pathlib import Path

# A exceção vale só no cabeçalho do arquivo (primeiras linhas), e não em qualquer comentário.
EXCECAO = re.compile(r"^\s*(//|#|\*|/\*)[ \t]*sem-teste:[ \t]*\S", re.MULTILINE)
LINHAS_DO_CABECALHO = 15
JAVA = re.compile(r"^((?:libs|services)/[^/]+)/src/(main|test)/java/(?:.+/)?(\w+)\.java$")
FRONT = re.compile(r"^frontend/src/.+\.tsx?$")
FRONT_TESTE = re.compile(r"\.test\.tsx?$")
FRONT_SEM_REGRA = re.compile(r"\.d\.ts$|^frontend/src/(main\.tsx|mocks/browser\.ts|test/)")
PYTHON = re.compile(r"^(scripts/(?:.+/)?)(\w+)\.py$")
IMPORTACAO = re.compile(r"""(?:from|import)\s*\(?\s*['"](\.{1,2}/[^'"]+)['"]""")


def _ler(caminho: Path) -> str:
    try:
        return caminho.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return ""


def tem_excecao(fonte: str) -> bool:
    cabecalho = "\n".join(fonte.splitlines()[:LINHAS_DO_CABECALHO])
    return EXCECAO.search(cabecalho) is not None


def area_de(arquivo: str) -> tuple[str, bool] | None:
    """(área, é teste?) de um arquivo; None se não é código que a regra olha."""
    if m := JAVA.match(arquivo):
        if m.group(2) == "main" and (
            m.group(3).endswith("Application") or m.group(3) == "package-info"
        ):
            return None
        return m.group(1), m.group(2) == "test"
    if FRONT.match(arquivo):
        if FRONT_TESTE.search(arquivo):
            return "frontend", True
        return (None if FRONT_SEM_REGRA.search(arquivo) else ("frontend", False))
    if m := PYTHON.match(arquivo):
        return m.group(1).rstrip("/"), m.group(2).startswith("test_")
    return None


def _resolver_ts(origem: Path, caminho: str) -> Path | None:
    base = (origem.parent / caminho).resolve()
    for candidato in (base, *(base.with_name(base.name + e) for e in (".ts", ".tsx"))):
        if candidato.is_file():
            return candidato
    for e in ("index.ts", "index.tsx"):
        if (base / e).is_file():
            return base / e
    return None


def alcancados_por_testes(raiz: Path) -> set[Path]:
    """Arquivos do frontend que algum teste importa, direta ou indiretamente."""
    src = raiz / "frontend/src"
    pendentes = [t.resolve() for t in src.rglob("*.test.ts*")]
    vistos: set[Path] = set(pendentes)
    while pendentes:
        atual = pendentes.pop()
        for caminho in IMPORTACAO.findall(_ler(atual)):
            alvo = _resolver_ts(atual, caminho)
            if alvo and alvo not in vistos:
                vistos.add(alvo)
                pendentes.append(alvo)
    return vistos


def verificar(raiz: Path, alterados: list[str], novos: list[str]) -> list[str]:
    """Problemas encontrados (lista vazia quando está tudo certo)."""
    producao: dict[str, list[str]] = {}
    com_teste: set[str] = set()
    for arquivo in dict.fromkeys(alterados + novos):
        area = area_de(arquivo)
        caminho = raiz / arquivo
        if area is None or not caminho.is_file():
            continue
        nome, teste = area
        if teste:
            com_teste.add(nome)
        elif not tem_excecao(_ler(caminho)):
            producao.setdefault(nome, []).append(arquivo)

    problemas = [
        f"{area}: mudou código de produção sem mudar nenhum teste ({', '.join(arquivos)})"
        for area, arquivos in producao.items()
        if area not in com_teste
    ]
    novos_front = [n for n in novos if n in producao.get("frontend", [])]
    if novos_front:
        alcancados = alcancados_por_testes(raiz)
        problemas += [
            f"{n}: arquivo novo que nenhum teste importa (nem indiretamente)"
            for n in novos_front
            if (raiz / n).resolve() not in alcancados
        ]
    return problemas


def _git(raiz: Path, *args: str) -> list[str]:
    saida = subprocess.run(
        ["git", *args], cwd=raiz, capture_output=True, text=True, check=True
    ).stdout
    return [linha for linha in saida.splitlines() if linha.strip()]


SEPARADORES = {"&&", "||", ";", "|", "&"}


def comandos_git(comando: str) -> list[tuple[str, list[str]]]:
    """(subcomando, argumentos) de cada git do comando, ignorando o texto dentro de aspas."""
    try:
        lex = shlex.shlex(comando, posix=True, punctuation_chars=";&|")
        lex.whitespace_split = True
        tokens = list(lex)
    except ValueError:
        return []
    partes: list[list[str]] = [[]]
    for t in tokens:
        if t in SEPARADORES or set(t) <= set(";&|"):
            partes.append([])
        else:
            partes[-1].append(t)
    gits = []
    for p in partes:
        if not p or p[0] != "git":
            continue
        i = 1
        # Opções globais do git: -C <dir>, -c <k=v>, --no-pager...
        while i < len(p) and p[i].startswith("-"):
            i += 2 if p[i] in ("-C", "-c") else 1
        if i < len(p):
            gits.append((p[i], p[i + 1 :]))
    return gits


def arquivos_do_hook(raiz: Path, comando: str) -> tuple[list[str], list[str]] | None:
    """Arquivos que o commit do comando vai levar (alterados, novos); None se não há commit."""
    gits = comandos_git(comando)
    commits = [args for sub, args in gits if sub == "commit"]
    if not commits:
        return None
    alterados = _git(raiz, "diff", "--cached", "--name-only", "--diff-filter=MR")
    novos = _git(raiz, "diff", "--cached", "--name-only", "--diff-filter=A")
    for args in commits:
        if any(a == "--all" or re.fullmatch(r"-[a-zA-Z]*a[a-zA-Z]*", a) for a in args):
            alterados += _git(raiz, "diff", "--name-only", "--diff-filter=MR")
    # "git add X && git commit": o add ainda não rodou; entra o que ele vai pôr no stage.
    for sub, args in gits:
        if sub != "add":
            continue
        caminhos = [a for a in args if not a.startswith("-")]
        if any(a in ("-A", "--all", "-u", "--update") for a in args):
            caminhos = ["."]
        if not caminhos:
            continue
        alterados += _git(raiz, "diff", "--name-only", "--diff-filter=MR", "--", *caminhos)
        novos += _git(raiz, "ls-files", "--others", "--exclude-standard", "--", *caminhos)
    return alterados, novos


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("arquivos", nargs="*", help="arquivos alterados")
    parser.add_argument("--novos", nargs="*", default=[], help="arquivos criados")
    parser.add_argument("--staged", action="store_true", help="o próximo commit")
    parser.add_argument("--todos", action="store_true", help="inclui alterados fora do stage (-a)")
    parser.add_argument("--base", help="compara com esta ref (ex.: origin/main)")
    parser.add_argument("--hook", action="store_true", help="lê o JSON do hook do Claude Code")
    parser.add_argument("--raiz", type=Path, default=Path.cwd())
    args = parser.parse_args(argv)

    alterados, novos = list(args.arquivos), list(args.novos)
    if args.hook:
        try:
            comando = json.load(sys.stdin).get("tool_input", {}).get("command", "")
        except (ValueError, AttributeError):
            return 0
        do_hook = arquivos_do_hook(args.raiz, comando or "")
        if do_hook is None:
            return 0
        alterados += do_hook[0]
        novos += do_hook[1]
    if args.staged:
        alterados += _git(args.raiz, "diff", "--cached", "--name-only", "--diff-filter=MR")
        novos += _git(args.raiz, "diff", "--cached", "--name-only", "--diff-filter=A")
    if args.todos:
        alterados += _git(args.raiz, "diff", "--name-only", "--diff-filter=MR")
    if args.base:
        faixa = f"{args.base}...HEAD"
        alterados += _git(args.raiz, "diff", "--name-only", "--diff-filter=MR", faixa)
        novos += _git(args.raiz, "diff", "--name-only", "--diff-filter=A", faixa)

    problemas = verificar(args.raiz, alterados, novos)
    if not problemas:
        return 0
    print("Código sem teste:", file=sys.stderr)
    for p in problemas:
        print(f"  - {p}", file=sys.stderr)
    print(
        "Escreva ou ajuste o teste (o subagente testador ajuda). Se não houver regra para testar,"
        " ponha um comentário 'sem-teste: <motivo>' no arquivo.",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    sys.exit(main())
