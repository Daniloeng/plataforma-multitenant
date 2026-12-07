// Apoio dos testes de contrato do frontend (Dia 14, ADR-0019): o frontend é o consumidor das APIs
// e grava um pact por provedor em pacts/frontend-<provedor>.json, na raiz do repositório. Cada
// serviço verifica o seu pact no `mvn verify` (classe *PactTest).
//
// Os clientes de src/api montam a URL com window.location.origin; aqui a origem é a do mock server
// do Pact, e a sessão (token de demonstração e tenant) é a do usuário de cada cenário.

import { PactV4, MatchersV3 } from '@pact-foundation/pact';
import { fileURLToPath } from 'node:url';
import { setSessionProvider } from '../api/http';

/** Pasta dos pacts, versionada na raiz do repositório. */
export const PACTS_DIR = fileURLToPath(new URL('../../../pacts', import.meta.url));

/** Nome do consumidor em todos os pacts HTTP. */
export const CONSUMIDOR = 'frontend';

export type Provedor =
  'catalogo-service' | 'pedidos-service' | 'pagamentos-service' | 'tenant-service';

export function novoPact(provedor: Provedor): PactV4 {
  return new PactV4({ consumer: CONSUMIDOR, provider: provedor, dir: PACTS_DIR, logLevel: 'warn' });
}

/**
 * Usuários de demonstração (os do modo demo, src/auth/demoUsers.ts). No serviço, o gateway troca o
 * token pelos cabeçalhos X-Usuario, X-Papeis e X-Cliente-Id; a verificação do provedor faz o
 * mesmo com o token `demo-<usuario>`.
 */
export const USUARIOS = {
  admin: { token: 'demo-admin', tenant: null },
  ana: { token: 'demo-ana', tenant: 'distribuidora-aurora' },
  bruno: { token: 'demo-bruno', tenant: 'farmaceutica-boa-saude' },
} as const;

export type Usuario = keyof typeof USUARIOS;

/** Entra como `usuario` e aponta os clientes da API para o mock server do Pact. */
export function sessaoDe(usuario: Usuario, origem: string): void {
  const { token, tenant } = USUARIOS[usuario];
  (globalThis as { window?: unknown }).window = { location: { origin: origem } };
  setSessionProvider({
    getAccessToken: () => token,
    getTenantId: () => tenant,
    onUnauthorized: () => undefined,
  });
}

/** Cabeçalhos que o frontend manda e o provedor precisa receber. */
export function cabecalhosDe(usuario: Usuario): Record<string, string> {
  const { token, tenant } = USUARIOS[usuario];
  return tenant === null
    ? { Authorization: `Bearer ${token}` }
    : { Authorization: `Bearer ${token}`, 'X-Tenant-Id': tenant };
}

const { like, regex, integer } = MatchersV3;

/** Content-Type JSON (com ou sem charset). */
export const JSON_CT = { 'Content-Type': regex(/^application\/json.*/.source, 'application/json') };
/** Content-Type de Problem Details. */
export const PROBLEMA_CT = {
  'Content-Type': regex(/^application\/problem\+json.*/.source, 'application/problem+json'),
};

/** Data-hora ISO 8601 em UTC. */
export function dataHora(exemplo = '2026-11-26T09:00:00Z') {
  return regex(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})$/.source, exemplo);
}

/** Dinheiro em centavos (inteiro) e moeda BRL. */
export function dinheiro(centavos: number) {
  return { centavos: integer(centavos), moeda: like('BRL') };
}

/** Problem Details (RFC 9457) com o `type` exato da plataforma. */
export function problema(tipo: string, status: number) {
  return {
    type: `https://plataforma.dev.br/problemas/${tipo}`,
    title: like('Título do problema'),
    status,
  };
}
