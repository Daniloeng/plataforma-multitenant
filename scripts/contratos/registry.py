#!/usr/bin/env python3
"""Os schemas do repositório são compatíveis com os que o Pulsar já guardou? (Dia 14, ADR-0019)

Para cada evento de libs/contracts/src/main/avro, pergunta ao Schema Registry do Pulsar se o schema
atual pode ser registrado no tópico do evento (x-topico), pela política do namespace (FULL):

    POST /admin/v2/schemas/{tenant}/{namespace}/{topico}/compatibility

Roda no job do Compose do CI depois dos testes de ponta a ponta, quando os serviços já publicaram
com o schema da imagem. O BaselineCompatibilityTest compara com a versão publicada no repositório;
este script compara com o que está no broker. O Pulsar 4.0 responde compatibility:true para tópico
sem schema (nada a quebrar) e HTTP 500 com IncompatibleSchemaException quando o schema quebra a
política, em vez de compatibility:false (conferido contra o apachepulsar/pulsar:4.0.7).

Uso: python3 scripts/contratos/registry.py [--admin http://localhost:8080] [--raiz .] [--resumo]
Sai com 1 se algum schema for incompatível ou se o broker responder erro.
"""

from __future__ import annotations

import argparse
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

AVRO = Path("libs/contracts/src/main/avro")


def carregar_schemas(raiz: Path) -> list[dict]:
    """Os .avsc do repositório, com os tipos nomeados (Plano, NivelIsolamento) já embutidos."""
    arquivos = sorted((raiz / AVRO).rglob("*.avsc"))
    schemas = [json.loads(a.read_text(encoding="utf-8")) for a in arquivos]
    nomeados = {nome_completo(s): s for s in schemas if s.get("type") in ("enum", "fixed")}
    return [embutir(s, nomeados, set()) for s in schemas if "x-topico" in s]


def nome_completo(schema: dict) -> str:
    nome = schema["name"]
    return nome if "." in nome or not schema.get("namespace") else f"{schema['namespace']}.{nome}"


def embutir(tipo, nomeados: dict, vistos: set):
    """Troca a referência a um tipo nomeado pela definição dele, na primeira vez que aparece."""
    if isinstance(tipo, str):
        if tipo in nomeados and tipo not in vistos:
            vistos.add(tipo)
            return nomeados[tipo]
        return tipo
    if isinstance(tipo, list):
        return [embutir(t, nomeados, vistos) for t in tipo]
    if isinstance(tipo, dict):
        copia = dict(tipo)
        if copia.get("type") == "record":
            copia["fields"] = [
                {**c, "type": embutir(c["type"], nomeados, vistos)} for c in copia["fields"]
            ]
        elif copia.get("type") == "array":
            copia["items"] = embutir(copia["items"], nomeados, vistos)
        return copia
    return tipo


def caminho_do_topico(topico: str) -> str:
    """persistent://plataforma/pedidos/pedido.criado.v1 → plataforma/pedidos/pedido.criado.v1"""
    prefixo = "persistent://"
    if not topico.startswith(prefixo) or topico.count("/") != 4:
        raise ValueError(f"tópico fora do padrão: {topico}")
    return topico[len(prefixo):]


def conferir(admin: str, schema: dict) -> dict:
    """Resultado de um evento: evento, tópico, situação (compativel, incompativel ou erro)."""
    topico = schema["x-topico"]
    url = f"{admin.rstrip('/')}/admin/v2/schemas/{caminho_do_topico(topico)}/compatibility"
    corpo = json.dumps({"type": "AVRO", "schema": json.dumps(schema), "properties": {}}).encode()
    pedido = urllib.request.Request(
        url, data=corpo, method="POST", headers={"Content-Type": "application/json"}
    )
    base = {"evento": schema["x-evento"], "topico": topico}
    try:
        with urllib.request.urlopen(pedido, timeout=10) as resposta:
            dados = json.loads(resposta.read() or b"{}")
    except urllib.error.HTTPError as e:
        motivo = e.read().decode("utf-8", "replace")
        if "IncompatibleSchemaException" in motivo:
            return {**base, "situacao": "incompativel", "detalhe": primeira_linha(motivo)}
        return {**base, "situacao": "erro", "detalhe": f"HTTP {e.code}"}
    except (urllib.error.URLError, OSError) as e:
        return {**base, "situacao": "erro", "detalhe": str(e)}
    politica = dados.get("schemaCompatibilityStrategy", "?")
    if dados.get("compatibility") is True:
        return {**base, "situacao": "compativel", "detalhe": politica}
    return {**base, "situacao": "incompativel", "detalhe": politica}


def primeira_linha(motivo: str) -> str:
    """A primeira linha útil do erro do broker (o resto é o schema inteiro e o stacktrace)."""
    try:
        motivo = json.loads(motivo).get("reason", motivo)
    except (ValueError, AttributeError):
        pass
    for linha in motivo.splitlines():
        linha = linha.strip(" -")
        if linha and "unexpected error" not in linha:
            return linha.split(": Unable to read schema")[0][:200]
    return "schema incompatível"


def resumo_markdown(resultados: list[dict]) -> str:
    linhas = [
        "### Schemas no registry do Pulsar",
        "",
        "| Evento | Tópico | Situação | Política |",
        "|---|---|---|---|",
    ]
    for r in resultados:
        linhas.append(f"| `{r['evento']}` | `{r['topico']}` | {r['situacao']} | {r['detalhe']} |")
    return "\n".join(linhas) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--admin", default="http://localhost:8080")
    parser.add_argument("--raiz", default=".")
    parser.add_argument("--resumo", action="store_true", help="imprime uma tabela em Markdown")
    args = parser.parse_args(argv)
    resultados = [conferir(args.admin, s) for s in carregar_schemas(Path(args.raiz))]
    if args.resumo:
        print(resumo_markdown(resultados))
    else:
        for r in resultados:
            print(f"{r['situacao']:13} {r['evento']:22} {r['topico']} ({r['detalhe']})")
    falhas = [r for r in resultados if r["situacao"] in ("incompativel", "erro")]
    if not resultados:
        print("Nenhum schema de evento encontrado.", file=sys.stderr)
        return 1
    return 1 if falhas else 0


if __name__ == "__main__":
    sys.exit(main())
