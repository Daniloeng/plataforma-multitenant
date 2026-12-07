// Contrato frontend → pagamentos-service (pacts/frontend-pagamentos-service.json).
import { MatchersV3 } from '@pact-foundation/pact';
import { describe, expect, it } from 'vitest';
import { getPagamento, listLancamentos, listPagamentos } from '../api/pagamentos';
import { JSON_CT, cabecalhosDe, dataHora, dinheiro, novoPact, sessaoDe } from '../test/pact';

const { like, eachLike, regex } = MatchersV3;

const PAGAMENTO = 'pag-distribuidora-0004';
const PEDIDO = 'ped-distribuidora-0004';

function pagamento(id: string) {
  return {
    id: like(id),
    pedidoId: like(PEDIDO),
    status: regex('^(AUTORIZANDO|APROVADO|RECUSADO|ESTORNADO)$', 'APROVADO'),
    valor: dinheiro(231820),
    criadoEm: dataHora(),
  };
}

describe('contrato do frontend com o pagamentos-service', () => {
  const pact = novoPact('pagamentos-service');

  it('lista os pagamentos do tenant', async () => {
    await pact
      .addInteraction()
      .given(`o pagamento ${PAGAMENTO} do pedido ${PEDIDO} foi aprovado`)
      .uponReceiving('a listagem de pagamentos do tenant')
      .withRequest('GET', '/api/v1/pagamentos', (b) =>
        b.query({ limite: '20' }).headers(cabecalhosDe('ana')),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({ itens: eachLike(pagamento(PAGAMENTO)) }),
      )
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        expect((await listPagamentos()).itens[0]?.pedidoId).toBe(PEDIDO);
      });
  });

  it('consulta um pagamento', async () => {
    await pact
      .addInteraction()
      .given(`o pagamento ${PAGAMENTO} do pedido ${PEDIDO} foi aprovado`)
      .uponReceiving('a consulta de um pagamento')
      .withRequest('GET', `/api/v1/pagamentos/${PAGAMENTO}`, (b) => b.headers(cabecalhosDe('ana')))
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({ ...pagamento(PAGAMENTO), id: PAGAMENTO, status: 'APROVADO' }),
      )
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        expect((await getPagamento(PAGAMENTO)).status).toBe('APROVADO');
      });
  });

  it('lista o extrato do ledger com o saldo', async () => {
    await pact
      .addInteraction()
      .given(`o pagamento ${PAGAMENTO} do pedido ${PEDIDO} foi aprovado`)
      .uponReceiving('o extrato do ledger do tenant')
      .withRequest('GET', '/api/v1/ledger/lancamentos', (b) =>
        b.query({ limite: '20' }).headers(cabecalhosDe('ana')),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({
          itens: eachLike({
            id: like('lan-1'),
            pagamentoId: like(PAGAMENTO),
            conta: regex('^(CAIXA_GATEWAY|RECEITA_TENANT|ESTORNOS)$', 'CAIXA_GATEWAY'),
            natureza: regex('^(DEBITO|CREDITO)$', 'DEBITO'),
            valor: dinheiro(231820),
            ocorridoEm: dataHora(),
          }),
          saldo: dinheiro(231820),
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        const extrato = await listLancamentos();
        expect(extrato.itens[0]?.pagamentoId).toBe(PAGAMENTO);
        expect(extrato.saldo.moeda).toBe('BRL');
      });
  });
});
