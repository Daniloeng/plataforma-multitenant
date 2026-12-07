# ADR-0017: Estratégia de testes baseada em risco, com rastreabilidade verificada no CI

- **Status:** Aceito
- **Data:** 2026-12-07

## Contexto
O MVP1 está pronto (Dia 11) e os Dias 12 a 22 são de QA, terminando numa decisão go/no-go. Até
aqui a regra era só cobertura de linhas ≥ 80% por módulo. Cobertura não diz quais riscos de
negócio estão protegidos (vazamento entre tenants, cobrança duplicada, evento perdido), nem se a
pirâmide tem a forma certa: o catalogo-service, por exemplo, só tem testes de integração. Uma
planilha de riscos à parte desatualiza no primeiro refactor, porque ninguém percebe quando um teste
citado some.

## Decisão
- A estratégia é **baseada em risco**: cada risco tem probabilidade e impacto de 1 a 3, mitigação,
  os testes que o mitigam (arquivo e método) e, se faltar teste, a **lacuna** com o dia do plano em
  que será tratada.
- Os riscos, os critérios go/no-go e o cronograma ficam num arquivo versionado,
  `docs/qualidade/estrategia.json`; a explicação para pessoas fica em
  `docs/qualidade/estrategia-de-testes.md` e a Definition of Done em
  `docs/qualidade/definition-of-done.md`.
- `scripts/qualidade/qualidade.py` (Python, só biblioteca padrão) valida a estratégia e gera o
  **inventário de testes por nível** (`inventario-testes.json`), classificando cada teste pelo que
  ele usa (Testcontainers, Spring, render) e não pelo nome. O CI roda com `--check`: falha se um
  teste citado num risco deixar de existir ou se o inventário estiver desatualizado.
- A página **Qualidade** do frontend lê esses arquivos em build time, como a página Arquitetura lê
  os contratos.
- Mudanças são avaliadas pelo subagente `estrategista-qa`, que só edita `docs/qualidade/`.

## Consequências
- A rastreabilidade risco → teste é conferida a cada PR; renomear um teste citado exige atualizar
  a estratégia no mesmo PR.
- Todo PR que adiciona ou remove teste precisa regerar o inventário (um comando).
- A forma da pirâmide vira número visível, por módulo, e orienta onde escrever o próximo teste.
- A classificação por heurística pode errar em casos raros (um teste unitário que cita
  `MockMvc` num comentário vira componente); o custo é baixo e a regra está num lugar só.

## Alternativas consideradas
- **Planilha ou documento solto:** desatualiza sem aviso; não tem verificação.
- **Ferramenta de gestão de testes (TestRail, Xray, Zephyr):** paga ou presa a um serviço; o
  projeto é de custo zero e quer tudo versionado no repositório.
- **Anotar riscos nos próprios testes (`@Tag("R01")`):** espalha a matriz pelo código, não cobre
  lacunas (risco sem teste) nem o frontend e o CI; pode complementar no futuro.
