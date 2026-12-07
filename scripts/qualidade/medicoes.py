#!/usr/bin/env python3
"""Medições de qualidade dos testes (Dia 13): cobertura e mutation score por módulo.

Junta os relatórios que o build já produz e grava um JSON que a página Qualidade mostra:

- JaCoCo:  <módulo>/target/site/jacoco/jacoco.csv          (linhas e ramos)
- Vitest:  frontend/coverage/coverage-summary.json          (linhas e ramos)
- PIT:     <módulo>/target/pit-reports/mutations.xml        (mutantes por status)

Uso, a partir da raiz (depois de mvn verify, npm run test:coverage e do PIT):

    python3 scripts/qualidade/medicoes.py --saida docs/qualidade/medicoes.json \\
        --commit "$GITHUB_SHA" --data "$(date -u +%FT%TZ)"

O CI gera o arquivo a cada push na main e o GitHub Pages publica a versão mais recente. Só
biblioteca padrão.
"""

from __future__ import annotations

import argparse
import csv
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

# Status do PIT que contam como mutante detectado pelos testes.
DETECTADOS = {"KILLED", "TIMED_OUT", "MEMORY_ERROR", "RUN_ERROR"}
LIMITE_SOBREVIVENTES = 15


def modulo_de(relatorio: Path, raiz: Path) -> str:
    """libs/x/target/... → libs/x (o módulo é o caminho até o target)."""
    partes = relatorio.relative_to(raiz).parts
    return "/".join(partes[: partes.index("target")])


def percentual(cobertos: int, total: int) -> float | None:
    return round(100 * cobertos / total, 1) if total else None


def cobertura_jacoco(csv_path: Path) -> dict:
    linhas_ok = linhas_falta = ramos_ok = ramos_falta = 0
    with csv_path.open(encoding="utf-8") as f:
        for linha in csv.DictReader(f):
            linhas_ok += int(linha["LINE_COVERED"])
            linhas_falta += int(linha["LINE_MISSED"])
            ramos_ok += int(linha["BRANCH_COVERED"])
            ramos_falta += int(linha["BRANCH_MISSED"])
    return {
        "linhas": percentual(linhas_ok, linhas_ok + linhas_falta),
        "ramos": percentual(ramos_ok, ramos_ok + ramos_falta),
    }


def cobertura_vitest(resumo: Path) -> dict:
    total = json.loads(resumo.read_text(encoding="utf-8"))["total"]
    return {"linhas": total["lines"]["pct"], "ramos": total["branches"]["pct"]}


def mutacao_pit(xml_path: Path) -> dict:
    """Score = detectados / total; força dos testes = detectados / mutantes com cobertura."""
    por_status: dict[str, int] = {}
    sobreviventes: list[dict] = []
    for m in ET.parse(xml_path).getroot().iter("mutation"):
        status = m.get("status", "")
        por_status[status] = por_status.get(status, 0) + 1
        if status in ("SURVIVED", "NO_COVERAGE"):
            sobreviventes.append(
                {
                    "classe": m.findtext("mutatedClass", ""),
                    "metodo": m.findtext("mutatedMethod", ""),
                    "linha": int(m.findtext("lineNumber", "0") or 0),
                    "mutador": m.findtext("mutator", "").rsplit(".", 1)[-1],
                    "descricao": m.findtext("description", ""),
                    "status": status,
                }
            )
    total = sum(por_status.values())
    detectados = sum(q for s, q in por_status.items() if s in DETECTADOS)
    sem_cobertura = por_status.get("NO_COVERAGE", 0)
    # Sobreviventes primeiro (o teste passa pela linha e não percebe); depois sem cobertura.
    sobreviventes.sort(key=lambda s: (s["status"] != "SURVIVED", s["classe"], s["linha"]))
    return {
        "score": percentual(detectados, total),
        "forca": percentual(detectados, total - sem_cobertura),
        "total": total,
        "mortos": detectados,
        "sobreviventes": por_status.get("SURVIVED", 0),
        "semCobertura": sem_cobertura,
        "exemplos": sobreviventes[:LIMITE_SOBREVIVENTES],
    }


def medir(raiz: Path) -> dict:
    modulos: dict[str, dict] = {}
    for csv_path in sorted(raiz.glob("*/*/target/site/jacoco/jacoco.csv")):
        modulos.setdefault(modulo_de(csv_path, raiz), {})["cobertura"] = cobertura_jacoco(csv_path)
    resumo = raiz / "frontend/coverage/coverage-summary.json"
    if resumo.exists():
        modulos.setdefault("frontend", {})["cobertura"] = cobertura_vitest(resumo)
    for xml_path in sorted(raiz.glob("*/*/target/pit-reports/mutations.xml")):
        mutacao = mutacao_pit(xml_path)
        if mutacao["total"]:
            modulos.setdefault(modulo_de(xml_path, raiz), {})["mutacao"] = mutacao
    return {"modulos": [{"modulo": m, **v} for m, v in sorted(modulos.items())]}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--raiz", type=Path, default=Path.cwd())
    parser.add_argument("--saida", type=Path, required=True)
    parser.add_argument("--commit", default="")
    parser.add_argument("--data", default="")
    args = parser.parse_args(argv)

    medicoes = {"geradoEm": args.data, "commit": args.commit, **medir(args.raiz)}
    if not medicoes["modulos"]:
        print("ERRO nenhum relatório de cobertura ou mutação encontrado", file=sys.stderr)
        return 1
    args.saida.parent.mkdir(parents=True, exist_ok=True)
    args.saida.write_text(json.dumps(medicoes, ensure_ascii=False, indent=2) + "\n", "utf-8")
    for m in medicoes["modulos"]:
        cob = m.get("cobertura", {}).get("linhas")
        mut = m.get("mutacao", {}).get("score")
        print(f"{m['modulo']}: linhas {cob}% · mutação {mut}%")
    return 0


if __name__ == "__main__":
    sys.exit(main())
