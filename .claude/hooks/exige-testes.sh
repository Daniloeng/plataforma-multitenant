#!/usr/bin/env bash
# Hook PreToolUse do Claude Code (Dia 13): bloqueia o `git commit` que leva código de produção
# sem teste. Sai com código 2: o Claude Code cancela o comando e devolve a mensagem ao Claude, que
# escreve o teste (ou marca a exceção com `sem-teste: <motivo>`) e tenta de novo.
#
# A leitura do comando (git add ... && git commit, -a, git -C) e a regra estão em
# scripts/qualidade/exige_testes.py; o CI roda a mesma regra sobre o PR inteiro.
# Desligar numa sessão: CLAUDE_SKIP_TEST_GUARD=1.
[ "${CLAUDE_SKIP_TEST_GUARD:-}" = "1" ] && exit 0
cd "${CLAUDE_PROJECT_DIR:-$(git rev-parse --show-toplevel)}" || exit 0
python3 scripts/qualidade/exige_testes.py --hook || exit 2
