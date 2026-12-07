# Plataforma Multi-tenant

[![CI](https://github.com/Daniloeng/plataforma-multitenant/actions/workflows/ci.yml/badge.svg)](https://github.com/Daniloeng/plataforma-multitenant/actions/workflows/ci.yml)
[![GitHub Pages](https://github.com/Daniloeng/plataforma-multitenant/actions/workflows/pages.yml/badge.svg)](https://daniloeng.github.io/plataforma-multitenant/)

Aplicação-modelo para **estudo** de negócio, tecnologias e ferramentas: uma plataforma
**multi-tenant de pedidos B2B com pagamentos**, em microsserviços Java 21 + Spring Boot 3, um
MongoDB por serviço, Apache Pulsar como espinha dorsal de eventos e Kubernetes leve. Tudo com
ferramentas gratuitas.

**Demo:** <https://daniloeng.github.io/plataforma-multitenant/> (frontend em modo demo, API simulada)

## Estado atual: Dia 14 de 22 (fase de QA; MVP1 em `v0.1.0-mvp1`)

| Componente | Situação |
|---|---|
| `status-service` | ✅ Ativo: saúde de MongoDB x4, Pulsar e serviços em `GET /api/status`, com métricas por serviço (requisições, p99, erros, outbox e eventos) |
| Observabilidade | ✅ Métricas Prometheus em todo serviço, traces OpenTelemetry que atravessam o Pulsar, Grafana e Tempo no perfil `observabilidade` do Compose, 10 alertas testados com `promtool` e runbooks (ADR-0015) |
| Kubernetes | ✅ Chart Helm (`deploy/helm/plataforma`) testado num kind a cada PR; KEDA escala o pagamentos-service pelo backlog do Pulsar; GitOps com Argo CD (`deploy/argocd`); imagens no `ghcr.io` pelo workflow de release (ADR-0016) |
| Gateway + Keycloak | ✅ Ativo: única entrada (porta 8000), login OIDC, troca de tenant, rate limit por plano |
| Tenants | ✅ Ativo: cadastro em `/api/v1/tenants` (só `plataforma-admin`), publica `tenant.criado` e `tenant.alterado`; promoção de nível (`POST /api/v1/tenants/{id}/promocao`) com namespace Pulsar próprio para Bridge e Silo |
| Biblioteca comum | ✅ `platform-spring`: contexto de tenant, outbox transacional com lease do relay entre réplicas, consumidor padrão de eventos (`EventSubscriber`), identidade do gateway (`Caller`), database por tenant com migração online (ADR-0014) |
| Catálogo | ✅ Ativo: produtos e preços por tenant em `/api/v1/produtos`, limite de produtos por plano, publica `produto.alterado` e `preco.alterado` |
| Pedidos | ✅ Ativo: `/api/v1/pedidos` com preço da cópia local do catálogo, `Idempotency-Key`, cancelamento e histórico da saga; linha do tempo ao vivo (SSE) em `/api/v1/pedidos/{id}/linha-do-tempo`; tenants Bridge e Silo em database própria (`pedidos_t_<tenant>`), visível em `/api/v1/isolamento/pedidos` |
| Pagamentos | ✅ Ativo: cobra cada `pedido.criado` num gateway simulado (aprova até R$ 10.000,00), estorna pedidos cancelados, ledger de partida dobrada em `/api/v1/ledger/lancamentos`; Pedidos confirma, cancela recusados e expira PENDENTE após 15 min |
| Estratégia de testes | ✅ Baseada em risco (ADR-0017): 19 riscos com rastreabilidade até os testes conferida no CI, pirâmide medida por módulo, Definition of Done e 12 critérios go/no-go ([estratégia](docs/qualidade/estrategia-de-testes.md)); página **Qualidade** no frontend |
| Qualidade dos testes | ✅ Mutation testing com PIT no CI (ADR-0018): pagamentos 100%, pedidos 91,5% e catálogo 100% com testes rápidos (mínimo 60%); hook do Claude Code e job do CI barram código de produção sem teste; painel de cobertura e mutação na página Qualidade ([auditoria](docs/qualidade/auditoria-testes.md)) |
| Contratos | ✅ 10 eventos Avro, 6 APIs OpenAPI, 19 ADRs ([arquitetura](docs/arquitetura/event-storming.md)); testes de contrato com Pact (ADR-0019): 8 pacts em [`pacts/`](pacts) (16 interações do frontend com as APIs e 9 eventos Pulsar) verificados nos serviços a cada build, schemas conferidos com o registry do Pulsar no CI |
| Cobertura (linhas) | `platform-core` 100% · `contracts` 100% · `platform-spring` 88,3% · `gateway` 92,7% · `catalogo-service` 94,2% · `pedidos-service` 94,0% · `pagamentos-service` 99,1% · `tenant-service` 95,4% · `status-service` 99,0% · frontend 99,75% (mínimo exigido: 80%) |

## Arquitetura (visão alvo)

```
                ┌───────────────┐      JWT (Keycloak) → X-Tenant-Id
  Frontend ───▶ │    Gateway    │──────────────┬──────────────┬──────────────┐
 (React/Vite)   └───────────────┘              ▼              ▼              ▼
                         ┌──────────┐   ┌──────────┐   ┌──────────┐   ┌────────────┐
                         │ Tenants  │   │ Catálogo │   │ Pedidos  │   │ Pagamentos │
                         └────┬─────┘   └────┬─────┘   └────┬─────┘   └─────┬──────┘
                           MongoDB        MongoDB        MongoDB         MongoDB
                              └──────────────┴── Apache Pulsar (eventos) ──┘
```

- **Multi-tenancy** em três níveis de isolamento (Pool, Bridge, Silo), tenant resolvido uma vez no gateway.
- **Saga coreografada** de pedido e pagamento, com outbox transacional e consumo idempotente.
- **Metas:** p99 < 3 s obrigatório, alvo perto de 200 ms na escrita.

## Como rodar

Pré-requisitos: Java 21, Maven 3.9, Node 22, Docker.

```bash
# Infraestrutura + serviços (4 MongoDB, Pulsar, Keycloak, gateway, tenants, catálogo, pedidos, pagamentos, status)
docker compose -f infra/docker-compose.yml up -d --build --wait
infra/seed.sh                      # cria os tenants acme, globex e initech e produtos de exemplo
curl -s localhost:8000/api/status  # público

# Token de um usuário de demonstração (senha123: admin, ana, bruno) e chamada pelo gateway
TOKEN=$(curl -s localhost:8180/realms/plataforma/protocol/openid-connect/token \
  -d grant_type=password -d client_id=plataforma-cli -d username=ana -d password=senha123 | jq -r .access_token)
curl -s localhost:8000/api/v1/me -H "Authorization: Bearer $TOKEN" -H 'X-Tenant-Id: acme'

# Observabilidade: Prometheus (localhost:9090), Grafana (localhost:3000) e Tempo, com traces ligados
TRACING_EXPORT=true docker compose -f infra/docker-compose.yml --profile observabilidade up -d --build --wait

# Frontend contra a API real (http://localhost:5173)
cd frontend && npm ci && npm run dev

# Frontend sem backend (modo demo, API simulada com MSW)
cd frontend && VITE_DEMO=true npm run dev
```

| Porta | Serviço |
|---|---|
| 27017 a 27020 | MongoDB de tenants, catálogo, pedidos e pagamentos |
| 6650 / 8080 | Pulsar (binário / admin HTTP) |
| 8000 | gateway (única entrada das APIs; os serviços não ficam expostos) |
| 8180 | Keycloak (console `admin`/`admin`) |
| 9090 / 3000 / 3200 | Prometheus / Grafana / Tempo (só com `--profile observabilidade`) |
| 5173 | frontend (Vite) |

Memória: o Compose do Dia 1 usava cerca de 1,3 GB (medido com `docker stats`: Pulsar ~660 MB, cada MongoDB ~115 MB, status-service ~170 MB).

## Testes

```bash
mvn -B verify                   # unitários + integração (Testcontainers) + JaCoCo ≥ 80% + formatação
cd frontend && npm run test:coverage   # Vitest, falha abaixo de 80%
```

O CI (GitHub Actions) roda backend, frontend e um teste do **Compose inteiro**: sobe todos os
containers, exige `UP` em `/api/status` pelo gateway, cria tenants com token do Keycloak, confere
o `tenant.criado` no Pulsar, o `/api/v1/me`, os 403 de papel e de tenant, o limite do plano e
uma compra com repetição pela mesma `Idempotency-Key` e a saga de pagamento (aprovação, recusa acima
do limite e estorno), com a linha do tempo do pedido chegando pelo SSE, a promoção de nível e a
observabilidade: alertas testados com `promtool`, métricas na página de saúde, um líder do relay
por serviço, o painel do Grafana e um trace que vai do gateway ao pagamentos-service passando pelo
Pulsar. Nada entra na `main` com CI vermelho.

## Estrutura

```
libs/platform-core/       tipos compartilhados (TenantId, IsolationLevel)
libs/contracts/           eventos Avro, APIs OpenAPI e catálogo de eventos
libs/platform-spring/     base Spring comum: tenant por requisição, outbox, idempotência
services/gateway/         porta de entrada: JWT, tenant, rate limit e rotas (porta 8000)
services/tenant-service/  cadastro de tenants (porta 8081, só na rede interna)
services/catalogo-service/ produtos e preços por tenant (porta 8082, só na rede interna)
services/pedidos-service/ pedidos B2B com idempotência (porta 8083, só na rede interna)
services/pagamentos-service/ cobrança simulada, estorno e ledger (porta 8084, só na rede interna)
services/status-service/  saúde da plataforma (porta 8090)
frontend/                 React + Vite + TypeScript, publicado no GitHub Pages
infra/                    Docker Compose, realm do Keycloak, scripts do Pulsar, seed e observabilidade (Prometheus, alertas, Grafana, Tempo)
docs/qualidade/           estratégia de testes, riscos, Definition of Done e inventário de testes
scripts/qualidade/        inventário de testes, validação dos riscos, medições e regra de código sem teste (Python)
docs/runbooks/            o que fazer quando cada alerta dispara
docs/dias/                diário detalhado de cada dia
docs/adr/                 decisões de arquitetura
docs/arquitetura/         event storming e diagramas
CLAUDE.md                 regras e comandos para o Claude Code
.claude/                  hooks, subagentes (arquiteto, testador, estrategista-qa) e skills (adr, runbook) do Claude Code
```

## Diário de bordo

Cada dia equivale a ~10 h de trabalho executado pelo Claude Code e revisado pelo Danilo, e termina
com PR mergeado, tag `dia-NN`, frontend funcionando e esta seção atualizada.

### Dia 14: contratos entre serviços · [detalhes](docs/dias/14.md)

- **Feito:** testes de contrato guiados pelo consumidor com Pact. O frontend grava 16 interações
  com as quatro APIs de negócio e cada serviço verifica o pact dele no `mvn verify`. Os eventos do
  Pulsar têm 5 pacts de mensagem (9 eventos), verificados com o evento que o código de produção
  monta, e conferem também a chave do agregado. O CI regrava os pacts e falha se o versionado em
  `pacts/` for diferente, e pergunta ao registry do Pulsar se cada schema é compatível. Os mocks do
  modo demo são conferidos contra os pacts do frontend. ADR-0019. Seção **Contratos entre
  serviços** na página Qualidade.
- **Por quê:** a compatibilidade de schema protege o formato publicado, não o que cada consumidor
  usa; e a demo do Pages podia se afastar da API real sem ninguém perceber (riscos R06 e R16).
- **Como testar:** `cd frontend && npm run test:pact`,
  `mvn -B -q test -pl services/pedidos-service -am -Dtest='*PactTest' -Dsurefire.failIfNoSpecifiedTests=false`
  e a página `#/qualidade`.
- **Claude Code:** subagente novo `revisor-contratos`, que revisou o PR antes de abrir e achou o
  gateway simulado permissivo demais, a chave do evento sem conferência e a resposta real do
  registry do Pulsar diferente da simulada.

### Dia 13: qualidade dos testes · [detalhes](docs/dias/13.md)

- **Feito:** auditoria dos testes de dev; PIT no CI só com os testes rápidos e mínimo de 60% em
  pedidos, pagamentos e catálogo; ~230 testes unitários e de componente novos (pagamentos de 13%
  para 100%, pedidos de 24% para 91,5%, catálogo de 0% para 100%); hook `PreToolUse` e job do CI
  que barram código de produção sem teste; medições de cobertura e mutação publicadas no Pages
  depois de cada CI verde; ADR-0018. Painel **Cobertura e mutação** na página Qualidade.
- **Por quê:** cobertura de 94% a 99% escondia que a regra dos serviços só era conferida pelos
  testes de integração; o mutation score mostra se algum teste percebe quando o código muda.
- **Como testar:** `mvn -B -Djacoco.skip=true test-compile org.pitest:pitest-maven:mutationCoverage`
  e a página `#/qualidade`.
- **Claude Code:** hook que bloqueia commit sem teste; três subagentes `testador` em paralelo, um
  por serviço.

### Dia 12: estratégia de testes · [detalhes](docs/dias/12.md)

- **Feito:** plano de testes baseado em risco; análise com 19 riscos (probabilidade × impacto,
  mitigação, testes que mitigam e lacuna com dia); pirâmide medida por módulo por um script Python
  que classifica cada teste pelo que ele usa; Definition of Done em quatro níveis; os 12 critérios
  go/no-go com dia e situação; job `qualidade` no CI que falha se um teste citado sumir; ADR-0017.
  Página **Qualidade** com pirâmide, matriz de riscos, critérios, Definition of Done e cronograma.
- **Por quê:** daqui ao Dia 22 o trabalho é QA e termina num go/no-go; cobertura de 80% não diz
  quais riscos de negócio estão protegidos. A primeira análise achou pirâmide invertida no
  catalogo-service e no tenant-service.
- **Como testar:** `python3 scripts/qualidade/qualidade.py --check` e a página
  `#/qualidade` (também no GitHub Pages).
- **Claude Code:** subagente novo `estrategista-qa`, que revisou a estratégia antes do PR e achou
  dois testes citados no risco errado.

### Dia 11: Kubernetes e MVP1 · [detalhes](docs/dias/11.md)

- **Feito:** chart Helm com a plataforma inteira (MongoDB x4, Pulsar, Keycloak, gateway, serviços e
  status-service); job no CI que sobe um kind, instala o chart e testa de ponta a ponta; KEDA
  escalando o pagamentos-service pelo backlog do `pedido.criado`; duas réplicas do pedidos-service
  com um só líder do relay; Argo CD com app of apps; workflow de release com imagens no `ghcr.io`
  e a tag `v0.1.0-mvp1`; workflow do Claude Code no GitHub (só roda com o segredo
  `ANTHROPIC_API_KEY`); ADR-0016. A página de saúde mostra onde a plataforma está rodando.
- **Por quê:** o MVP1 fecha a fase de construção; daqui em diante o foco é QA, e um ambiente
  Kubernetes reproduzível em cada PR é a base para os testes de isolamento, E2E e caos.
- **Como testar:** `kind create cluster`, construa as imagens, `helm install` com
  `values-kind.yaml` e `helm test` (passo a passo em `docs/dias/11.md`).
- **Claude Code:** frontend por subagente em paralelo; revisão do `arquiteto`; workflow do Claude
  Code Action no GitHub.
- **Cobertura:** `platform-spring` 88,3%, `status-service` 99,0%, `pagamentos-service` 99,1%,
  frontend 99,75% de linhas.

### Dia 10: observabilidade · [detalhes](docs/dias/10.md)

- **Feito:** métricas Prometheus em todos os serviços (latência com histograma e tag de tenant,
  outbox, relay, consumo de eventos, migração de nível); traces OpenTelemetry que passam pelo
  outbox e pelo Pulsar; lease do relay para várias réplicas; Prometheus, Grafana e Tempo num perfil
  do Compose; 10 alertas com testes `promtool` e um runbook para cada; skill `runbook`; ADR-0015. A
  página de saúde mostra as métricas de cada serviço e um bloco de alertas.
- **Por quê:** a meta é p99 < 3 s e a fase seguinte é QA; sem medir não há o que certificar, e um
  alerta sem teste é palpite.
- **Como testar:** suba com `--profile observabilidade`, faça um pedido e abra o Grafana
  (localhost:3000) e o trace dele no Tempo; na página de saúde, veja requisições, p99 e eventos de
  cada serviço.
- **Claude Code:** frontend por subagente em paralelo a partir do contrato de `metrics`; revisão do
  `arquiteto`; skill nova `runbook` para investigar alertas.
- **Cobertura:** `platform-spring` 88,1%, `status-service` 99,0%, `gateway` 91,6%, frontend 99,7% de
  linhas.

### Dia 9: níveis Pool, Bridge e Silo · [detalhes](docs/dias/09.md)

- **Feito:** promoção de nível no tenant-service (`POST /api/v1/tenants/{id}/promocao`, só sobe)
  com namespace Pulsar próprio e cotas pelo plano; na biblioteca comum, a database por tenant
  (`TenantRoutingMongoDatabaseFactory`) e o job de migração online; o pedidos-service move os
  dados de um tenant promovido para `pedidos_t_<tenant>` em segundos; ADR-0014. No frontend, o
  selo do nível, o botão "Promover" e onde ficam os pedidos do tenant.
- **Por quê:** um cliente que cresce precisa de mais isolamento sem perder dados e sem parar os
  vizinhos.
- **Como testar:** como `admin`, promova `globex` para Bridge na página Tenants; como `ana`, veja
  em Pedidos "Migrando dados…" e, em seguida, a database dedicada.
- **Claude Code:** frontend em paralelo por subagente a partir do contrato; revisão do
  `arquiteto` focada em perda de dados na migração e vazamento entre tenants.

### Dia 8: saga completa e linha do tempo ao vivo · [detalhes](docs/dias/08.md)

- **Feito:** cada pedido guarda o histórico da saga (criado, pago, recusado, cancelado,
  estornado); Pedidos passa a consumir `pagamento.estornado`; a linha do tempo do pedido chega ao
  navegador por Server-Sent Events, alimentada por um change stream do MongoDB; ADR-0013. No
  frontend, o detalhe do pedido mostra a linha do tempo "Ao vivo".
- **Por quê:** depois do POST, o pedido muda sozinho por eventos de outro serviço. O comprador
  precisa ver isso acontecer, e o histórico precisa explicar cada passo da saga.
- **Como testar:** faça um pedido como `bruno` e abra o detalhe: "Pagamento aprovado" aparece
  sozinho; cancele e veja "Valor estornado" chegar. Com `curl -N` no endpoint `linha-do-tempo`.
- **Claude Code:** tela conferida com Playwright pelo subagente do frontend; revisão do
  `arquiteto` focada em concorrência e vazamento entre tenants no SSE.

### Dia 7: pagamentos, ledger e a saga do pedido · [detalhes](docs/dias/07.md)

- **Feito:** `pagamentos-service` que cobra cada `pedido.criado` num gateway simulado (aprova até
  R$ 10.000,00, recusa acima), estorna quando o pedido pago é cancelado e grava tudo num ledger de
  partida dobrada; Pedidos confirma o pedido aprovado, cancela o recusado e expira o PENDENTE
  esquecido; ADR-0012. No frontend, a aba **Pagamentos** com saldo e extrato, e o detalhe do pedido
  mostrando o pagamento chegar.
- **Por quê:** é o trecho da saga que move dinheiro. Reentrega, ordem trocada e cancelamento no
  meio da cobrança não podem cobrar duas vezes nem cobrar pedido cancelado.
- **Como testar:** como `bruno`, faça um pedido e veja-o passar de "Aguardando o pagamento." a
  "Pago."; como `ana`, abra a aba Pagamentos. Os comandos com `curl` estão no diário.
- **Cobertura:** `pagamentos-service` 99%, frontend 99,7% de linhas.
- **Claude Code:** frontend por subagente em background enquanto o backend era testado no Compose;
  revisão do `arquiteto` focada nas corridas da saga.

### Dia 6: pedidos com outbox e idempotência · [detalhes](docs/dias/06.md)

- **Feito:** `pedidos-service` com `/api/v1/pedidos` (criar, listar, detalhar, cancelar); preço
  e nome vindos da cópia local do catálogo, montada pelos eventos `produto.alterado` e
  `preco.alterado`; `Idempotency-Key` obrigatória com hash do corpo; comprador vê só os pedidos do
  próprio cliente; `pedido.criado` e `pedido.cancelado` pelo outbox; ADR-0011. No frontend, o
  **carrinho** na aba Produtos e a aba **Pedidos**.
- **Por quê:** o pedido é o começo da saga com dinheiro. Repetir um POST não pode gerar dois
  pedidos (nem duas cobranças no Dia 7), e o preço não pode vir do navegador.
- **Como testar:** entre como `bruno`, monte o carrinho em acme e faça o pedido; entre como `ana`
  e veja os pedidos de todos os clientes. Os comandos com `curl` estão no diário.
- **Cobertura:** `pedidos-service` 94%, frontend 99,7% de linhas.
- **Claude Code:** a assinatura de eventos do PR do Dia 5 trouxe a falha do CI de volta à sessão,
  que corrigiu um conflito de transação real antes do merge; frontend feito por subagente em
  background; revisão do `arquiteto`.

### Dia 5: catálogo de produtos por tenant · [detalhes](docs/dias/05.md)

- **Feito:** `catalogo-service` com `/api/v1/produtos` (cadastro, busca, paginação, preço, ativar
  e desativar), SKU único por tenant, comprador vê só produtos ativos e só gestor altera; limite
  de produtos por plano aprendido pelos eventos de tenant; `EventSubscriber` e `Caller` na
  biblioteca comum; rota no gateway; ADR-0010. No frontend, a aba **Produtos**.
- **Por quê:** é o primeiro serviço que consome eventos de outro, e o padrão de consumo (schema
  do escritor, idempotência, dead letter) serve aos Pedidos e Pagamentos.
- **Como testar:** `infra/seed.sh` cria produtos em acme e globex; entre como `ana` e veja a aba
  Produtos trocando de tenant, ou como `bruno` para ver o catálogo só de leitura.
- **Claude Code:** frontend em subagente de background a partir do contrato, revisão do
  `arquiteto`, `/code-review` e a skill `adr`.
- **Cobertura:** `catalogo-service` 94,2%, `platform-spring` 87,3%, frontend 99,97% de linhas.

### Dia 4: gateway, Keycloak e rate limit por tenant · [detalhes](docs/dias/04.md)

- **Feito:** Keycloak com o realm `plataforma` (papéis, tenants como grupos, usuários de demo);
  `services/gateway` com Spring Cloud Gateway validando o JWT, conferindo o tenant escolhido em
  `X-Tenant-Id`, aplicando o limite do plano (429 + `Retry-After`) e repassando a identidade
  verificada; `GET /api/v1/me`; catálogo de tenants no gateway por eventos; serviços fechados atrás
  do gateway; ADR-0009. No frontend: login (OIDC + PKCE), seletor de tenant, aba **Minha conta**
  com teste do limite e aba Tenants só para admin.
- **Por quê:** o tenant passa a vir do token, não do cliente (ADR-0005 e ADR-0007), e os próximos
  serviços já nascem protegidos sem lidar com JWT.
- **Como testar:** `docker compose ... up`, `infra/seed.sh` e `cd frontend && npm run dev`; entre
  como `ana`/`senha123` e troque entre acme e globex. No Pages, escolha um usuário de demonstração.
- **Claude Code:** subagente `arquiteto` revisando contrato e fronteiras, frontend em subagente de
  background, skill `adr` para o ADR-0009.
- **Cobertura:** `gateway` 91,1%, `platform-spring` 91,8%, frontend 99,7% de linhas.

### Dia 3: tenant-service, outbox e isolamento por tenant · [detalhes](docs/dias/03.md)

- **Feito:** biblioteca `platform-spring` (filtro `X-Tenant-Id`, guarda de gravação por tenant,
  outbox transacional com relay para o Pulsar, consumo idempotente); `tenant-service` com
  `POST/GET/PATCH /api/v1/tenants` publicando `tenant.criado` e `tenant.alterado`; status-service
  verificando o novo serviço; ADR-0008; aba **Tenants** no frontend.
- **Por quê:** é a base que Catálogo, Pedidos e Pagamentos vão reaproveitar. O outbox garante que
  nenhuma mudança fica sem evento, mesmo com o Pulsar fora do ar.
- **Como testar:** suba o Compose, crie um tenant com `curl` (acima) ou pela aba Tenants e confira
  `tenant.criado` em `localhost:8080/admin/v2/persistent/plataforma/tenants/tenant.criado.v1/stats`.
- **Cobertura:** `platform-spring` 91,0%, `tenant-service` 97,3%, frontend 99,7% de linhas.
- **Claude Code:** subagente `testador`, hook `Stop` que roda os testes rápidos antes de o Claude
  encerrar, e o frontend feito por um subagente em background a partir do contrato.

### Dia 2: event storming, contratos e ADRs · [detalhes](docs/dias/02.md)

- **Feito:** event storming do fluxo de pedido e pagamento; 10 eventos em Avro (com tópico, produtor
  e consumidores no próprio schema) e as classes Java geradas; 4 APIs em OpenAPI 3.1; 7 ADRs; página
  **Arquitetura** no frontend com diagramas, catálogo de eventos, matriz publica/consome e ADRs.
- **Por quê:** fixar os contratos antes dos serviços. Com compatibilidade FULL verificada no PR,
  uma mudança que quebraria um consumidor aparece como teste vermelho.
- **Como testar:** abra a aba Arquitetura (no Pages ou com `npm run dev`); para ver a proteção,
  adicione um campo sem default em um `.avsc` e rode `mvn -B verify -pl libs/contracts -am`.
- **Cobertura:** `contracts` 100%, frontend 99,7% de linhas.
- **Claude Code:** subagente de projeto `arquiteto` (achou 10 problemas, incluindo uma corrida
  entre tópicos que cobraria pedidos cancelados) e skill `adr`.

### Dia 1: fundação do monorepo · [detalhes](docs/dias/01.md)

- **Feito:** build Maven multi-módulo (Java 21, Spring Boot 3.5, Spotless, JaCoCo ≥ 80%);
  `platform-core` com `TenantId` e `IsolationLevel`; `status-service` que verifica os 4 MongoDB e o
  Pulsar em paralelo; Docker Compose com MongoDB por serviço (replica set de um nó) e Pulsar
  standalone com os namespaces `plataforma/*`; frontend com a página de status; CI com 3 jobs e
  deploy no GitHub Pages.
- **Por quê:** a página de status precisava de dados reais, e o `status-service` já fixa o padrão
  que os próximos serviços seguem (testes com Testcontainers, cobertura, Dockerfile, healthcheck).
- **Como testar:** `docker compose -f infra/docker-compose.yml up -d --build --wait` e abrir o
  frontend; pare um MongoDB (`docker compose -f infra/docker-compose.yml stop mongo-pedidos`) e
  a página passa para "Degradada".
- **Cobertura:** `platform-core` 100%, `status-service` 98,3%, frontend 100% de linhas.
- **Claude Code:** `CLAUDE.md`, hook `PostToolUse` de formatação e um subagente em background
  que construiu o frontend em paralelo ao backend.

## Plano de 22 dias

| Dia | Entrega | Frontend |
|---|---|---|
| 1 ✅ | Monorepo, CLAUDE.md, Docker Compose, CI, GitHub Pages | Status da plataforma |
| 2 ✅ | Event storming, contratos Avro e OpenAPI, ADRs | Arquitetura e catálogo de eventos |
| 3 ✅ | Biblioteca comum (tenant context, outbox, idempotência) e Tenant Service | Criar e listar tenants |
| 4 ✅ | Keycloak, Spring Cloud Gateway, rate limit por tenant | Login e troca de tenant |
| 5 ✅ | Catálogo | Produtos por tenant |
| 6 ✅ | Pedidos com outbox | Carrinho e pedido |
| 7 ✅ | Pagamentos: autorização, captura, ledger | Pagamento e extrato |
| 8 ✅ | Saga completa | Linha do tempo do pedido (SSE) |
| 9 ✅ | Níveis Pool, Bridge e Silo | Selo e promoção de nível |
| 10 ✅ | Observabilidade (OpenTelemetry, Prometheus, Grafana) | Saúde por serviço |
| 11 ✅ | Helm, kind, KEDA, Argo CD; **MVP1** | MVP1 completo |
| 12 ✅ | Estratégia de testes: plano, riscos, pirâmide e Definition of Done | Página Qualidade |
| 13 ✅ | Auditoria dos testes e mutação (PIT); código sem teste barrado | Cobertura e mutation score |
| 14 ✅ | Testes de contrato (Pact) e compatibilidade de schemas | Situação dos contratos |
| 15 a 17 | Isolamento, E2E, consistência de eventos | Painéis de qualidade |
| 18 a 22 | Performance (k6), caos, segurança, pipeline de certificação, **go/no-go v1.0.0** | Painel go/no-go |
