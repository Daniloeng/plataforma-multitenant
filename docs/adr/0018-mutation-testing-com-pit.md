# ADR-0018: Mutation testing com PIT nos testes rápidos e código sem teste barrado

- **Status:** Aceito
- **Data:** 2026-12-07

## Contexto
A cobertura de linhas passa de 80% em todo módulo desde o Dia 1, mas cobertura só diz que a linha
rodou. A estratégia de testes (ADR-0017) tem o risco R13, "testes passam sem detectar defeitos", e
o critério C10 pede mutation score ≥ 60% em Pedidos e Pagamentos. Os testes de integração sobem
MongoDB e Pulsar em contêiner: rodar o PIT com eles levaria horas, porque cada mutante reexecuta
os testes que o cobrem.

## Decisão
- Usamos **PIT** (`pitest-maven` com o plugin JUnit 5), configurado no `pom.xml` raiz, rodando só
  os **testes que não são `*IT`**. O score mede o quanto a base da pirâmide protege a regra de
  negócio; consulta ao MongoDB e fiação continuam provadas pelos `*IT`.
- Ficam fora da mutação as classes sem regra: `*Application`, `*Indexes` e `*Properties`.
- **Limite de 60%** (`pit.limite`) em pedidos, pagamentos e catálogo; nos outros módulos o PIT só
  mede. O job `mutacao` do CI roda a cada PR (cerca de 6 minutos) e falha abaixo do limite.
- `scripts/qualidade/medicoes.py` junta JaCoCo, Vitest e PIT num `medicoes.json`. O CI gera o
  arquivo e o GitHub Pages publica o da última execução verde da `main` na página Qualidade; uma
  cópia fica em `docs/qualidade/medicoes.json` para o modo local.
- **Código de produção sem teste não entra:** uma mudança (commit ou PR) que altera produção de
  um módulo Java, do frontend ou de uma pasta de scripts precisa alterar teste da mesma área;
  arquivo novo do frontend precisa ser importado por algum teste. Um hook `PreToolUse` do Claude
  Code aplica a regra ao `git commit`; o CI aplica ao PR. Exceção explícita com um comentário
  `sem-teste: <motivo>` no cabeçalho do arquivo.

## Consequências
- Teste que só passa pela linha sem conferir o resultado aparece como mutante sobrevivente, com
  classe e linha, no painel.
- Escrever regra de negócio em classe testável sem contêiner passa a compensar: é o que o score
  enxerga.
- O CI ganha um job de cerca de 6 minutos, em paralelo com os outros.
- A regra "mudou produção, mudou teste" é grosseira: um refactor puro precisa tocar algum teste ou
  marcar a exceção. Preferimos o falso positivo visível a código novo sem teste.
- O GitHub Pages passa a publicar depois do CI verde da `main` (gatilho `workflow_run`), e não
  mais a cada push.

## Alternativas consideradas
- **PIT com os `*IT`:** mataria mais mutantes, mas levaria horas por execução.
- **Só cobertura com limite maior (90%):** continua sem medir asserção.
- **SonarCloud:** opcional no plano; o Danilo preferiu deixar para depois dos Dias 12 a 14.
- **Hook que exige um arquivo de teste por classe:** falha com regra testada de forma indireta
  (componente testado pela página, controller pelo `*IT`) e gera exceções demais.
