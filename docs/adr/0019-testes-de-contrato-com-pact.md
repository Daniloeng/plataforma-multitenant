# ADR-0019: Testes de contrato guiados pelo consumidor com Pact

- **Status:** Aceito
- **Data:** 2026-12-07

## Contexto
Os contratos já são publicados desde os primeiros dias: eventos Avro com compatibilidade FULL contra uma linha
de base e APIs em OpenAPI. Isso protege o formato, não o uso. Um campo que o schema permite remover
(porque tem default) pode ser justamente o que um consumidor lê; uma resposta pode continuar
válida no OpenAPI e deixar de ter o que o frontend espera. A estratégia de testes (ADR-0017) tem o
risco R06, "mudança de contrato quebra outro serviço", e o R16, "demo do GitHub Pages diverge da
API real", ambos com lacuna para o Dia 14. Os serviços trocam eventos pelo Pulsar em Avro binário
e o frontend fala com as APIs pelo gateway, que troca o JWT pelos cabeçalhos `X-Usuario`,
`X-Papeis` e `X-Cliente-Id`.

## Decisão
- **Pact (especificação V4)**, sem Pact Broker: os pacts ficam versionados em `pacts/`, um arquivo
  por par `<consumidor>-<provedor>.json`. O CI regenera os pacts e falha se o versionado for
  diferente do gerado; os provedores verificam sempre o arquivo versionado.
- **HTTP, frontend como consumidor:** `@pact-foundation/pact` nos testes
  `frontend/src/contratos/*.pact.test.ts` (`npm run test:pact`, em Node, sem o MSW). Os clientes de
  `src/api` de verdade fazem as chamadas contra o mock server do Pact, com os usuários de
  demonstração. Cada serviço verifica o pact em `FrontendPactTest` com `pact-jvm` e MockMvc: os
  controllers e o `ApiErrors` reais, o `TenantContextFilter` e um **gateway simulado** que troca o
  token `demo-<usuario>` pelos cabeçalhos do gateway; o serviço de domínio é dublê, preparado por
  estado do provedor (`@State`).
- **Eventos, pacts de mensagem:** o consumidor descreve em JSON só os campos que usa e, nos
  metadados, o tópico do `EventCatalog` e o campo que é a chave do agregado (a ordem do Key_Shared
  depende dela), e o teste entrega o evento ao efeito que o serviço registra no
  `EventSubscriber` (`*EventosPactTest`). O produtor verifica em `EventosPublicadosPactTest` com o
  evento montado pelo código de produção (serviço real, banco e outbox dublês). O Avro vira JSON
  pela `AvroJson` (uuid e enum como texto, `timestamp-millis` como ISO 8601).
- O apoio comum fica em `libs/contract-testing` (dependência só de teste).
- **Schema no broker:** no CI do Compose, `scripts/contratos/registry.py` pergunta ao registry do
  Pulsar se o schema atual de cada evento é compatível com o que está no tópico (política FULL do
  namespace).
- **Mocks do modo demo:** `mocksSeguemOsPacts.test.ts` repete cada interação dos pacts do frontend
  contra os handlers do MSW.
- Os pacts ficam fora do PIT: provam o formato trocado, não a regra.

## Consequências
- Remover ou renomear um campo que algum consumidor usa quebra o build do provedor, com a
  interação e o campo na mensagem de erro.
- Trocar a chave de agregado de um evento (por exemplo, `pagamentoId` no lugar de `pedidoId`)
  quebra a verificação pelos metadados. O tópico vem do `EventCatalog` dos dois lados: no pact ele
  documenta o par, e quem protege o tópico é o catálogo de eventos e o E2E.
- O gateway simulado troca o token pelos cabeçalhos e recusa tenant fora da lista do usuário, com
  os usuários do modo demo; catálogo de tenants (suspenso, inexistente) e rate limit continuam
  provados só nos testes do gateway.
- Campo opcional que pode vir nulo (como `proximoCursor`) não entra no pact: o Pact V4 não
  expressa "texto ou nulo" sem matcher de plugin.
- A verificação HTTP não sobe o serviço inteiro: o que está abaixo do controller é dublê. As
  consultas e a fiação continuam com os `*IT`, e o fluxo inteiro com o E2E do CI.
- Sem broker, não há "can-i-deploy" por versão: quem garante é o monorepo, porque produtor e
  consumidor mudam no mesmo PR.
- Os eventos de tenant ainda não têm pact de pedidos, pagamentos e gateway, e o gateway não
  verifica pact do frontend (lacuna do R06, Dia 15).

## Alternativas consideradas
- **Spring Cloud Contract:** guiado pelo produtor e só JVM; o frontend ficaria de fora.
- **Pact Broker (ou PactFlow):** serviço a mais para operar ou pagar; o monorepo dispensa.
- **Validar respostas contra o OpenAPI:** confere o publicado, não o que cada consumidor usa
  (continua no `OpenApiContractsTest`).
- **Verificação HTTP com o serviço inteiro (Testcontainers):** mais fiel, mas cada estado do
  provedor precisaria montar dados com ids fixos no MongoDB, e o teste ficaria lento para um
  contrato.
