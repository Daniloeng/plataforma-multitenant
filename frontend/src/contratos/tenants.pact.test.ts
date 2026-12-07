// Contrato frontend → tenant-service (pacts/frontend-tenant-service.json). API administrativa:
// só plataforma-admin, sem X-Tenant-Id.
import { MatchersV3 } from '@pact-foundation/pact';
import { describe, expect, it } from 'vitest';
import { createTenant, listTenants, promoteTenant } from '../api/tenants';
import { JSON_CT, cabecalhosDe, dataHora, novoPact, sessaoDe } from '../test/pact';

const { like, eachLike, regex, boolean } = MatchersV3;

const PLANO = regex('^(GRATUITO|PROFISSIONAL|EMPRESARIAL)$', 'PROFISSIONAL');
const NIVEL = regex('^(POOL|BRIDGE|SILO)$', 'POOL');

describe('contrato do frontend com o tenant-service', () => {
  const pact = novoPact('tenant-service');

  it('lista os tenants da plataforma', async () => {
    await pact
      .addInteraction()
      .given('o tenant atacado-vale-verde existe no nível BRIDGE')
      .uponReceiving('a listagem de tenants')
      .withRequest('GET', '/api/v1/tenants', (b) =>
        b.query({ limite: '20' }).headers(cabecalhosDe('admin')),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({
          itens: eachLike({
            id: like('atacado-vale-verde'),
            nome: like('Atacado Vale Verde'),
            plano: PLANO,
            nivelIsolamento: NIVEL,
            ativo: boolean(true),
            criadoEm: dataHora(),
          }),
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('admin', mock.url);
        expect((await listTenants()).itens.length).toBeGreaterThan(0);
      });
  });

  it('cadastra um tenant novo no plano Gratuito', async () => {
    await pact
      .addInteraction()
      .given('o tenant mercado-pact não existe')
      .uponReceiving('o cadastro de um tenant')
      .withRequest('POST', '/api/v1/tenants', (b) =>
        b
          .headers({ ...cabecalhosDe('admin'), 'Content-Type': 'application/json' })
          .jsonBody({ id: 'mercado-pact', nome: 'Mercado Pact', plano: 'GRATUITO' }),
      )
      .willRespondWith(201, (b) =>
        b.headers(JSON_CT).jsonBody({
          id: 'mercado-pact',
          nome: 'Mercado Pact',
          plano: 'GRATUITO',
          nivelIsolamento: 'POOL',
          ativo: true,
          criadoEm: dataHora(),
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('admin', mock.url);
        const criado = await createTenant({
          id: 'mercado-pact',
          nome: 'Mercado Pact',
          plano: 'GRATUITO',
        });
        expect(criado.nivelIsolamento).toBe('POOL');
      });
  });

  it('promove um tenant para o nível Silo', async () => {
    await pact
      .addInteraction()
      .given('o tenant atacado-vale-verde existe no nível BRIDGE')
      .uponReceiving('a promoção de um tenant para SILO')
      .withRequest('POST', '/api/v1/tenants/atacado-vale-verde/promocao', (b) =>
        b
          .headers({ ...cabecalhosDe('admin'), 'Content-Type': 'application/json' })
          .jsonBody({ nivelIsolamento: 'SILO' }),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({
          id: 'atacado-vale-verde',
          nome: like('Atacado Vale Verde'),
          plano: PLANO,
          nivelIsolamento: 'SILO',
          ativo: boolean(true),
          criadoEm: dataHora(),
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('admin', mock.url);
        expect((await promoteTenant('atacado-vale-verde', 'SILO')).nivelIsolamento).toBe('SILO');
      });
  });
});
