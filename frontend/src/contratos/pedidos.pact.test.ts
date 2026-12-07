// Contrato frontend → pedidos-service (pacts/frontend-pedidos-service.json).
import { MatchersV3 } from '@pact-foundation/pact';
import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/http';
import { cancelarPedido, createPedido, getPedido, listPedidos } from '../api/pedidos';
import {
  JSON_CT,
  PROBLEMA_CT,
  cabecalhosDe,
  dataHora,
  dinheiro,
  novoPact,
  problema,
  sessaoDe,
} from '../test/pact';

const { like, eachLike, integer, regex } = MatchersV3;

const PRODUTO = 'prd-farmaceutica-boa-saude-001';
const PENDENTE = 'ped-farmaceutica-0008';

function pedido(id: string, status: string) {
  return {
    id: like(id),
    clienteId: 'cli-bruno',
    status,
    itens: eachLike({
      produtoId: like(PRODUTO),
      quantidade: integer(2),
      sku: like('DIP-500-CX10'),
      nome: like('Dipirona 500 mg'),
      precoUnitario: dinheiro(22450),
    }),
    total: dinheiro(44900),
    criadoEm: dataHora(),
  };
}

describe('contrato do frontend com o pedidos-service', () => {
  const pact = novoPact('pedidos-service');

  it('cria um pedido com Idempotency-Key e preço do catálogo', async () => {
    await pact
      .addInteraction()
      .given(`o produto ${PRODUTO} está ativo no catálogo local`)
      .uponReceiving('a criação de um pedido')
      .withRequest('POST', '/api/v1/pedidos', (b) =>
        b
          .headers({
            ...cabecalhosDe('bruno'),
            'Content-Type': 'application/json',
            'Idempotency-Key': 'pact-chave-0001',
          })
          .jsonBody({ itens: [{ produtoId: PRODUTO, quantidade: 2 }] }),
      )
      .willRespondWith(201, (b) =>
        b.headers(JSON_CT).jsonBody({
          ...pedido('ped-novo', 'PENDENTE'),
          itens: eachLike({
            produtoId: PRODUTO,
            quantidade: 2,
            sku: like('DIP-500-CX10'),
            nome: like('Dipirona 500 mg'),
            precoUnitario: dinheiro(22450),
          }),
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('bruno', mock.url);
        const { pedido: criado, replayed } = await createPedido(
          { itens: [{ produtoId: PRODUTO, quantidade: 2 }] },
          'pact-chave-0001',
        );
        expect(criado.status).toBe('PENDENTE');
        expect(replayed).toBe(false);
      });
  });

  it('lista os pedidos do cliente', async () => {
    await pact
      .addInteraction()
      .given(`o pedido ${PENDENTE} do cliente cli-bruno está pendente`)
      .uponReceiving('a listagem dos pedidos do comprador')
      .withRequest('GET', '/api/v1/pedidos', (b) =>
        b.query({ limite: '20' }).headers(cabecalhosDe('bruno')),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({ itens: eachLike(pedido(PENDENTE, 'PENDENTE')) }),
      )
      .executeTest(async (mock) => {
        sessaoDe('bruno', mock.url);
        const pagina = await listPedidos();
        expect(pagina.itens[0]?.clienteId).toBe('cli-bruno');
      });
  });

  it('consulta um pedido do cliente', async () => {
    await pact
      .addInteraction()
      .given(`o pedido ${PENDENTE} do cliente cli-bruno está pendente`)
      .uponReceiving('a consulta de um pedido')
      .withRequest('GET', `/api/v1/pedidos/${PENDENTE}`, (b) => b.headers(cabecalhosDe('bruno')))
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({
          ...pedido(PENDENTE, 'PENDENTE'),
          id: PENDENTE,
          // A linha do tempo da tela de pedidos (historicoDe) lê os marcos.
          historico: eachLike({
            tipo: regex('^(CRIADO|PAGO|RECUSADO|CANCELADO|ESTORNADO)$', 'CRIADO'),
            em: dataHora(),
          }),
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('bruno', mock.url);
        expect((await getPedido(PENDENTE)).id).toBe(PENDENTE);
      });
  });

  it('responde 404 para um pedido que não existe', async () => {
    await pact
      .addInteraction()
      .uponReceiving('a consulta de um pedido inexistente')
      .withRequest('GET', '/api/v1/pedidos/ped-inexistente', (b) =>
        b.headers(cabecalhosDe('bruno')),
      )
      .willRespondWith(404, (b) => b.headers(PROBLEMA_CT).jsonBody(problema('nao-encontrado', 404)))
      .executeTest(async (mock) => {
        sessaoDe('bruno', mock.url);
        const erro = await getPedido('ped-inexistente').catch((e: unknown) => e);
        expect((erro as ApiError).httpStatus).toBe(404);
      });
  });

  it('cancela um pedido pendente a pedido do cliente', async () => {
    await pact
      .addInteraction()
      .given(`o pedido ${PENDENTE} do cliente cli-bruno está pendente`)
      .uponReceiving('o cancelamento de um pedido pendente')
      .withRequest('POST', `/api/v1/pedidos/${PENDENTE}/cancelamento`, (b) =>
        b.headers(cabecalhosDe('bruno')),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({
          ...pedido(PENDENTE, 'CANCELADO'),
          id: PENDENTE,
          motivoCancelamento: 'SOLICITADO_PELO_CLIENTE',
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('bruno', mock.url);
        const cancelado = await cancelarPedido(PENDENTE);
        expect(cancelado.status).toBe('CANCELADO');
        expect(cancelado.motivoCancelamento).toBe('SOLICITADO_PELO_CLIENTE');
      });
  });
});
