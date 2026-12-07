# Auditoria dos testes de dev (Dia 13)

- **Data:** 2026-12-07
- **Pergunta:** os testes que existem desde o Dia 1 detectam defeitos, ou só passam pelas linhas?
- **Método:** inventário por nível (`scripts/qualidade/qualidade.py`), cobertura do JaCoCo e do
  Vitest e **mutation testing com PIT** usando só os testes rápidos (unitários e de componente, sem
  os `*IT`). Decisão em [ADR-0018](../adr/0018-mutation-testing-com-pit.md).

## Achado principal: cobertura alta, proteção baixa

A cobertura de linhas passava de 80% em todos os módulos (88% a 100%). O PIT mostrou que, nos
serviços, quase toda essa cobertura vinha dos testes de integração: com os testes rápidos, a maior
parte dos mutantes sobrevivia ou nem era executada.

| Módulo | Linhas (com *IT) | Mutação antes | Mutação depois | O que mudou |
|---|---|---|---|---|
| `services/pagamentos-service` | 99,1% | 13% | **100%** | Partida dobrada, cobrança uma vez só, máquina de estados, erros |
| `services/pedidos-service` | 94,0% | 24% | **91,5%** | Preço da cópia local, idempotência, escopo do cliente, saga, linha do tempo |
| `services/catalogo-service` | 94,2% | 0% | **100%** | Primeiro teste unitário do módulo; limite do plano, SKU, cópia do tenant |
| `services/status-service` | 99,0% | 77% | 78% | — |
| `services/gateway` | 92,7% | 67% | 68% | — |
| `services/tenant-service` | 95,4% | 30% | 30% | Fica para o Dia 15 (lacuna do R13) |
| `libs/platform-spring` | 88,3% | 23% | 23% | Fica para o Dia 15 (lacuna do R13) |
| `libs/platform-core` | 100% | 100% | 100% | — |
| `libs/contracts` | 100% | 88% | 88% | — |

"Força dos testes" (mutantes detectados entre os que estão em código executado pelos testes
rápidos) é alta em quase todo módulo: o problema era **falta de teste rápido**, não asserção
fraca nos testes que existiam. A exceção é o gateway (82%): há asserções que não conferem tudo o
que o código faz; os sobreviventes estão no painel.

## Outros achados

1. **Pirâmide invertida** no catalogo-service (7 testes, todos de integração) e no tenant-service
   (11 de integração, 8 unitários). O catálogo foi corrigido (59 unitários e 8 de componente agora);
   o tenant-service continua invertido.
2. **`MongoCheckTest` subia Testcontainers com nome `*Test`**: rodava junto dos testes rápidos e
   exigia Docker. Renomeado para `MongoCheckIT`.
3. **Nenhum teste ignorado ou desligado** (busca por `@Disabled`, `.skip(` e `.only(`). Os 9
   `Thread.sleep` dos testes Java foram lidos um a um: 7 esperam o tempo passar de propósito
   (validade do lease, expiração do pedido) ou são laços de espera com condição, e 1 simula um
   serviço lento. Um é espera fixa por trabalho assíncrono e pode ficar instável em máquina
   lenta: `LinhaDoTempoTest` linha 107 (`Thread.sleep(200)` depois de `bater()`). Vai para a
   revisão de testes instáveis no Dia 15.
4. **Nenhum bug de produção** apareceu ao matar os mutantes. Os testes novos documentam o
   comportamento atual como especificação.
5. **Sobreviventes que ficam:** em pedidos, 13 sobreviventes e 15 sem cobertura, quase todos na
   `LinhaDoTempo`. São mutantes equivalentes (a versão é conferida duas vezes, um `if` que só decide
   log) ou dependem do change stream real, que fica com o `PedidosServiceIT`.

## O que passa a valer

- **Mutation score mínimo de 60%** em pedidos, pagamentos e catálogo (`pit.limite` no pom do
  módulo); o job `mutacao` do CI falha abaixo disso. Os outros módulos são medidos e aparecem no
  painel, sem limite.
- **Código sem teste não entra:** o hook `PreToolUse` do Claude Code bloqueia o `git commit` que
  muda código de produção sem mudar teste da mesma área, e o job `qualidade` do CI aplica a mesma
  regra ao PR inteiro (`scripts/qualidade/exige_testes.py`). Exceção só com um comentário
  `sem-teste: <motivo>` no arquivo.
- **Painel de cobertura e mutação** na página Qualidade, com as medições do último CI verde da
  `main`.

## Como repetir

```bash
mvn -B -Djacoco.skip=true test-compile org.pitest:pitest-maven:mutationCoverage   # ~6 min
python3 scripts/qualidade/medicoes.py --saida /tmp/medicoes.json                    # resumo
# relatório navegável: <módulo>/target/pit-reports/index.html
```
