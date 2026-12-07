#!/usr/bin/env bash
# Hook PreToolUse do Claude Code (Dia 13): bloqueia o `git commit` que leva código de produção
# sem teste. Sai com código 2: o Claude Code cancela o comando e devolve a mensagem ao Claude, que
# escreve o teste (ou marca a exceção com `sem-teste: <motivo>`) e tenta de novo.
#
# A regra está em scripts/qualidade/exige_testes.py; o CI roda a mesma regra sobre o PR inteiro.
# Desligar numa sessão: CLAUDE_SKIP_TEST_GUARD=1.
set -uo pipefail

[ "${CLAUDE_SKIP_TEST_GUARD:-}" = "1" ] && exit 0
input=$(cat)

# O comando que o Claude quer rodar (tool_input.command), lido sem depender de jq.
comando=$(printf '%s' "$input" | python3 -c 'import json,sys
try:
    print(json.load(sys.stdin).get("tool_input", {}).get("command", ""))
except Exception:
    pass')

# Só interessa git commit (também em "git add ... && git commit ...").
# git no começo do comando ou depois de ; && || | ( — "echo git commit" não conta.
printf '%s' "$comando" | grep -qE '(^|[;&|(])[[:space:]]*git([[:space:]]+-[^[:space:]]+)*[[:space:]]+commit\b' || exit 0

cd "${CLAUDE_PROJECT_DIR:-$(git rev-parse --show-toplevel)}" || exit 0

opcoes=(--staged)
# git commit -a / --all / -am também leva o que está alterado e não foi para o stage.
if printf '%s' "$comando" | grep -qE 'commit[^;&|]*[[:space:]](-[a-zA-Z]*a[a-zA-Z]*|--all)\b'; then
  opcoes+=(--todos)
fi
# "git add X && git commit": o add ainda não rodou; confere também o que está alterado.
if printf '%s' "$comando" | grep -qE '\bgit[[:space:]]+add\b'; then
  opcoes+=(--todos)
  # Arquivos novos ainda não rastreados entram pelo git add.
  mapfile -t novos < <(git ls-files --others --exclude-standard)
  opcoes+=("${novos[@]}")
fi

if ! saida=$(python3 scripts/qualidade/exige_testes.py "${opcoes[@]}" 2>&1); then
  printf '%s\n' "$saida" >&2
  exit 2
fi
exit 0
