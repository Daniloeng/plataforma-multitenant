// Testes de contrato (Pact) do frontend: `npm run test:pact`. Rodam em Node, sem o MSW do
// setup.ts, contra o mock server do Pact, e gravam pacts/frontend-<provedor>.json na raiz.
import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    environment: 'node',
    include: ['src/contratos/*.pact.test.ts'],
    globalSetup: ['./src/test/pact-global.ts'],
  },
});
