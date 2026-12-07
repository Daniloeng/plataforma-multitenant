# Estratégia de testes

- **Versão:** 1.0 (Dia 12, 2026-12-07)
- **Dono:** Danilo (QA); execução pelo Claude Code
- **Dados estruturados:** [`estrategia.json`](estrategia.json) (riscos, critérios go/no-go e
  cronograma) e [`inventario-testes.json`](inventario-testes.json) (gerado), lidos pela página
  **Qualidade** do frontend
- **Decisão:** [ADR-0017](../adr/0017-estrategia-de-testes-baseada-em-risco.md)

## 1. Objetivo

Chegar ao Dia 22 com uma decisão **go/no-go objetiva** para a versão 1.0.0: cada critério com um
limite medido e uma evidência gerada pelo pipeline, não por opinião. Os testes existem para reduzir
os riscos de negócio listados na seção 4; um teste que não reduz risco nenhum é custo.

## 2. Escopo

| Dentro | Fora (nesta versão) |
|---|---|
| gateway, tenant-service, catalogo-service, pedidos-service, pagamentos-service, status-service | Gateway de pagamento real (o simulado é o contrato) |
| Bibliotecas `platform-core`, `platform-spring` e `contracts` | Alta disponibilidade de MongoDB e Pulsar (um nó cada) |
| Eventos Pulsar e APIs REST entre serviços | Keycloak em modo produção |
| Frontend (modo real e modo demo do GitHub Pages) | Acessibilidade formal (WCAG) e testes em vários navegadores |
| Implantação: Compose, chart Helm no kind, KEDA | Carga acima da escala reduzida do estudo |

## 3. Abordagem: teste baseado em risco

1. Cada risco tem **probabilidade** e **impacto** de 1 a 3; a prioridade é o produto
   (6 a 9 alta, 3 a 4 média, 1 a 2 baixa). As notas medem o risco **inerente** (antes das
   mitigações): a prioridade diz quanto teste o risco merece; o que ainda falta está na lacuna.
2. Cada risco aponta para os **testes que o mitigam** (arquivo e método). O script
   `scripts/qualidade/qualidade.py --check` roda no CI e falha se um teste citado deixar de
   existir (o método Java precisa ser um `void nome(` de verdade, o passo do CI um `name:`): a
   rastreabilidade risco → teste não apodrece em silêncio.
3. O que ainda não tem teste vira **lacuna** com o **dia** do plano em que será tratada. Uma lacuna
   sem dia não passa na validação.
4. Risco alto com lacuna aberta no Dia 21 é argumento de NO-GO na reunião de decisão.

## 4. Análise de riscos

A matriz completa, com mitigação, testes e lacunas, está em `estrategia.json` e na página
**Qualidade**. Resumo dos riscos de prioridade alta (P × I ≥ 6):

| Id | Risco | P × I | Lacuna principal | Dia |
|---|---|---|---|---|
| R01 | Um tenant lê ou altera dados de outro | 2 × 3 | Suíte de acesso cruzado por serviço e nível | 15 |
| R02 | Pedido cobrado duas vezes ou pago sem registro | 2 × 3 | Conciliação e corrida entre réplicas | 17 |
| R04 | Evento perdido entre o banco e o Pulsar | 2 × 3 | Queda real do broker e do pod | 19 |
| R05 | Evento repetido ou fora de ordem muda o estado errado | 3 × 2 | Injeção de duplicados e fora de ordem | 17 |
| R06 | Mudança de contrato quebra outro serviço | 2 × 3 | Contrato guiado pelo consumidor (Pact) | 14 |
| R08 | Pedido repetido pela mesma compra | 3 × 2 | Nenhuma (coberto do unitário ao E2E) | — |
| R10 | Usuário faz o que o papel dele não permite | 2 × 3 | Varredura de rotas de escrita | 20 |
| R14 | Queda de MongoDB, Pulsar ou de um pod derruba a plataforma | 2 × 3 | Caos: só a detecção é testada | 19 |
| R15 | Vulnerabilidade em dependência ou imagem | 2 × 3 | Nenhuma varredura | 20 |
| R18 | Pedido expirado com pagamento capturado e sem estorno | 2 × 3 | Cenário entre os dois serviços | 17 |

Achados da primeira análise (Dia 12):

- **catalogo-service não tem teste unitário:** os 7 testes são de integração. A pirâmide dele é
  invertida; regras como limite do plano e validação de SKU só são verificadas com MongoDB e
  Pulsar de pé, o que é lento e localiza mal a falha. Prioridade do Dia 13.
- **tenant-service também tem mais integração (11) do que unitários (8):** a página Qualidade marca
  os dois módulos como pirâmide invertida.
- **pagamentos-service tem 4 testes de integração** cobrindo aprovação, recusa, cancelamento e
  isolamento. A cobertura de linhas é alta (99%), mas a regra da partida dobrada não tem teste
  unitário próprio (R03); é o primeiro alvo da mutação.
- **`MongoCheckTest` sobe Testcontainers com nome `*Test`:** roda junto dos testes rápidos
  (`-Dtest='!*IT'`) e exige Docker. Renomeado para `MongoCheckIT` no Dia 13.
- **Dia 13:** a [auditoria dos testes](auditoria-testes.md) mostrou que a cobertura alta dos
  serviços vinha dos testes de integração; com PIT, pagamentos, pedidos e catálogo passaram a ter
  mutation score de 92% a 100% com testes rápidos.
- **R13 (testes que não detectam defeito)** não tem mitigação além da cobertura: cobertura mede
  linha executada, não asserção. É o motivo do PIT no Dia 13.

## 5. Níveis de teste e pirâmide

O inventário (`inventario-testes.json`) classifica cada teste pelo que ele **usa**, não pelo nome
do arquivo:

| Nível | Regra de classificação | Ferramentas | Quando roda |
|---|---|---|---|
| Unitário | Nada de Spring nem infraestrutura | JUnit 5, AssertJ, Mockito, Vitest | Todo commit (hook `Stop`) e todo PR |
| Componente | Sobe o Spring ou uma fatia web; no frontend, renderiza tela | Spring Boot Test, MockMvc, WebTestClient, Testing Library + MSW | Todo PR |
| Integração | Sobe MongoDB e/ou Pulsar reais | Testcontainers (`*IT`) | Todo PR |
| Contrato | Módulo `libs/contracts` ou classe de contrato (alguns, como `SerializationTest`, são unitários de fato; a regra simples aceita essa inflação) | Compatibilidade Avro, regras OpenAPI; Pact (Dia 14) | Todo PR |
| Ponta a ponta | Passos do CI que conferem a plataforma inteira de pé | Compose e kind no GitHub Actions; REST Assured e Playwright (Dia 16) | Todo PR |
| Não funcional | Carga, caos e segurança | k6, Chaos Mesh, Toxiproxy, Trivy, ZAP | Noturno e pré-release (Dias 18 a 20) |

**Forma desejada:** a base larga de unitários, a ponta estreita de E2E. Regra prática: uma regra
de negócio pura (cálculo, máquina de estados, validação) tem teste unitário; o teste de integração
confere a **ligação** com MongoDB e Pulsar, não repete todos os casos da regra.

## 6. Ambientes e massa de dados

| Ambiente | Para quê | Massa |
|---|---|---|
| Testcontainers (local e CI) | Unitário, componente, integração | Criada por cada teste, tenant aleatório por teste |
| Docker Compose (local e CI) | E2E de API e smoke | `infra/seed.sh` (acme, globex, initech) |
| kind efêmero no GitHub Actions | Homologação: E2E, isolamento, carga e caos | Massa sintética em Python (Dia 16), recriada a cada execução |
| GitHub Pages (modo demo) | Demonstração e testes de UI sem backend | Mocks do MSW |

Não há homologação permanente (decisão de 2026-12-07: sem VPS). Todo resultado de homologação vem
de um cluster criado e destruído na mesma execução, então a execução precisa ser reproduzível do
zero.

## 7. Critérios de entrada e de saída

- **Entrada de um PR na revisão:** CI verde, inventário atualizado, risco novo registrado se a
  mudança cria um.
- **Saída de um PR (merge):** a Definition of Done ([`definition-of-done.md`](definition-of-done.md))
  cumprida.
- **Entrada na certificação (Dia 21):** todos os critérios go/no-go com evidência gerada pelo
  pipeline; nenhuma lacuna de risco alto sem dono.
- **Saída (Dia 22):** GO, GO condicional (risco aceito, dono e prazo) ou NO-GO (o que precisa mudar).

## 8. Critérios go/no-go

Os 12 critérios do plano, com o dia em que cada evidência nasce e a situação atual, estão em
`estrategia.json` (`criterios`) e na página **Qualidade**. Um bloqueante não atendido é NO-GO; um
não bloqueante pode virar GO condicional.

## 9. Papéis

| Papel | Quem | Responsabilidade |
|---|---|---|
| Dono da qualidade | Danilo | Prioriza riscos, aceita ou rejeita a Definition of Done, decide o go/no-go |
| Estrategista de QA | Subagente `estrategista-qa` | Avalia o risco de cada mudança e mantém a matriz e a rastreabilidade |
| Testes | Subagente `testador` | Escreve os testes que a estratégia pede |
| Arquitetura | Subagente `arquiteto` | Revisa contratos e fronteiras antes do PR |
| Revisão de código | `/code-review` | Achados de correção em todo PR |

## 10. Métricas acompanhadas

- Testes por nível e por módulo (forma da pirâmide), a cada PR.
- Cobertura de linhas por módulo (≥ 80%) e mutation score (PIT, só testes rápidos; ≥ 60% em
  Pedidos, Pagamentos e Catálogo, exigido pelo CI; ADR-0018), no painel da página Qualidade.
- Riscos por prioridade e quantos têm lacuna aberta.
- Taxa de testes instáveis (reexecuções que mudam de resultado) e defeitos escapados, a partir do
  Dia 16.

## 11. Cronograma

| Dia | Tema |
|---|---|
| 12 | Estratégia, riscos, pirâmide e Definition of Done |
| 13 | Auditoria dos testes e mutation testing (PIT) |
| 14 | Contratos (Pact) e compatibilidade de schemas |
| 15 | Integração e componente; suíte de isolamento multi-tenant |
| 16 | E2E de API e de UI; massa sintética |
| 17 | Consistência de eventos e conciliação |
| 18 | Performance (k6) |
| 19 | Resiliência (caos) e ensaio de rollback |
| 20 | Segurança |
| 21 | Pipeline de certificação do release candidate |
| 22 | Go/no-go e versão 1.0.0 |

## Como manter este documento

- Mudou um teste citado num risco? Rode `python3 scripts/qualidade/qualidade.py` e ajuste o
  `estrategia.json` se ele reclamar.
- Mudança que cria um risco: peça ao subagente `estrategista-qa` para avaliá-la; ele propõe a
  entrada no `estrategia.json`.
- A versão sobe quando muda a abordagem, não quando entra um risco.
