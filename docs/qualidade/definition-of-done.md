# Definition of Done

Uma entrega só está pronta quando todos os itens do nível dela estão cumpridos. Os itens
marcados com **(CI)** são conferidos automaticamente; os demais, na revisão. A página
**Qualidade** do frontend lê este arquivo: mantenha um item por linha, começando com `- [ ]`.

## Funcionalidade

- [ ] Regra de negócio nova tem teste unitário que falha sem ela
- [ ] Toda leitura e gravação nova tem teste de que o tenant A não enxerga nem altera dado do tenant B
- [ ] Toda escrita nova exige papel (`caller.requireAnyRole`) e tem teste do 403
- [ ] Evento novo ou alterado tem `.avsc` no catálogo e teste de compatibilidade (CI)
- [ ] Consumidor novo tem teste de reentrega do mesmo `eventId` sem repetir o efeito
- [ ] Erros em Problem Details (RFC 9457) com teste do código e do `type`
- [ ] Risco novo registrado em `docs/qualidade/estrategia.json` com mitigação ou lacuna e dia

## Pull request

- [ ] CI verde: testes, cobertura ≥ 80% por módulo e no frontend, formatação (CI)
- [ ] Inventário de testes atualizado e rastreabilidade dos riscos válida (CI)
- [ ] Nenhum teste desligado, ignorado ou com `Thread.sleep` para esperar evento
- [ ] `/code-review` sem achado importante aberto
- [ ] Revisão do subagente `arquiteto` quando muda contrato ou fronteira entre serviços
- [ ] ADR quando há decisão de arquitetura

## Dia do plano

- [ ] PR mergeado na `main` e tag `dia-NN` criada (CI)
- [ ] Frontend do GitHub Pages mostra a funcionalidade do dia (CI)
- [ ] Diário de bordo no README e `docs/dias/NN.md` com o que foi feito, por quê e como testar
- [ ] Recursos do Claude Code usados registrados no diário

## Release

- [ ] Todos os critérios go/no-go bloqueantes atendidos com evidência do pipeline
- [ ] Nenhum risco de prioridade alta com lacuna aberta sem dono e prazo
- [ ] Rollback ensaiado em homologação
- [ ] Decisão registrada (GO, GO condicional ou NO-GO) com os argumentos de cada papel
