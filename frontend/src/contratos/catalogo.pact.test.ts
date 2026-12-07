// Contrato frontend → catalogo-service (pacts/frontend-catalogo-service.json).
import { MatchersV3 } from '@pact-foundation/pact';
import { describe, expect, it } from 'vitest';
import { createProduto, getProduto, listProdutos, updatePreco } from '../api/catalogo';
import { ApiError } from '../api/http';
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

const { like, eachLike, integer, string } = MatchersV3;

const PRODUTO = 'prd-distribuidora-aurora-001';

function produto(id: string, sku: string, nome: string, centavos: number) {
  return {
    id: like(id),
    sku: like(sku),
    nome: like(nome),
    preco: dinheiro(centavos),
    ativo: like(true),
    criadoEm: dataHora(),
    atualizadoEm: dataHora(),
  };
}

describe('contrato do frontend com o catalogo-service', () => {
  const pact = novoPact('catalogo-service');

  it('lista uma página de produtos com o uso do plano', async () => {
    await pact
      .addInteraction()
      .given('o tenant distribuidora-aurora tem produtos no catálogo')
      .uponReceiving('a listagem de produtos do tenant')
      .withRequest('GET', '/api/v1/produtos', (b) =>
        b
          .query({ limite: '20' })
          .headers({ ...cabecalhosDe('ana'), Accept: like('application/json') }),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({
          itens: eachLike(produto(PRODUTO, 'ARZ-T1-5KG', 'Arroz agulhinha tipo 1', 15990)),
          total: integer(8),
          limitePlano: integer(500),
          plano: string('PROFISSIONAL'),
          usados: integer(8),
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        const pagina = await listProdutos();
        expect(pagina.itens[0]?.id).toBe(PRODUTO);
        expect(pagina.limitePlano).toBe(500);
      });
  });

  it('busca um produto pelo id', async () => {
    await pact
      .addInteraction()
      .given(`o produto ${PRODUTO} existe`)
      .uponReceiving('a consulta de um produto')
      .withRequest('GET', `/api/v1/produtos/${PRODUTO}`, (b) => b.headers(cabecalhosDe('ana')))
      .willRespondWith(200, (b) =>
        b
          .headers(JSON_CT)
          .jsonBody(produto(PRODUTO, 'ARZ-T1-5KG', 'Arroz agulhinha tipo 1', 15990)),
      )
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        expect((await getProduto(PRODUTO)).sku).toBe('ARZ-T1-5KG');
      });
  });

  it('cadastra um produto novo', async () => {
    const novo = {
      sku: 'CHA-MAT-250',
      nome: 'Chá mate 250 g',
      preco: { centavos: 1890, moeda: 'BRL' },
    };
    await pact
      .addInteraction()
      .given('o SKU CHA-MAT-250 não existe no tenant distribuidora-aurora')
      .uponReceiving('o cadastro de um produto')
      .withRequest('POST', '/api/v1/produtos', (b) =>
        b.headers({ ...cabecalhosDe('ana'), 'Content-Type': 'application/json' }).jsonBody(novo),
      )
      .willRespondWith(201, (b) =>
        b.headers(JSON_CT).jsonBody({
          ...produto('prd-novo', 'CHA-MAT-250', 'Chá mate 250 g', 1890),
          sku: 'CHA-MAT-250',
          nome: 'Chá mate 250 g',
          preco: { centavos: 1890, moeda: 'BRL' },
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        const criado = await createProduto(novo);
        expect(criado.sku).toBe('CHA-MAT-250');
        expect(criado.ativo).toBe(true);
      });
  });

  it('recusa um SKU que já existe no tenant', async () => {
    const repetido = {
      sku: 'ARZ-T1-5KG',
      nome: 'Arroz repetido',
      preco: { centavos: 100, moeda: 'BRL' },
    };
    await pact
      .addInteraction()
      .given(`o produto ${PRODUTO} existe`)
      .uponReceiving('o cadastro de um SKU repetido')
      .withRequest('POST', '/api/v1/produtos', (b) =>
        b
          .headers({ ...cabecalhosDe('ana'), 'Content-Type': 'application/json' })
          .jsonBody(repetido),
      )
      .willRespondWith(409, (b) => b.headers(PROBLEMA_CT).jsonBody(problema('sku-duplicado', 409)))
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        const erro = await createProduto(repetido).catch((e: unknown) => e);
        expect(erro).toBeInstanceOf(ApiError);
        expect((erro as ApiError).problemType).toBe(
          'https://plataforma.dev.br/problemas/sku-duplicado',
        );
      });
  });

  it('troca o preço de um produto', async () => {
    await pact
      .addInteraction()
      .given(`o produto ${PRODUTO} existe`)
      .uponReceiving('a troca de preço de um produto')
      .withRequest('PUT', `/api/v1/produtos/${PRODUTO}/preco`, (b) =>
        b
          .headers({ ...cabecalhosDe('ana'), 'Content-Type': 'application/json' })
          .jsonBody({ centavos: 16490, moeda: 'BRL' }),
      )
      .willRespondWith(200, (b) =>
        b.headers(JSON_CT).jsonBody({
          ...produto(PRODUTO, 'ARZ-T1-5KG', 'Arroz agulhinha tipo 1', 16490),
          id: PRODUTO,
          preco: { centavos: 16490, moeda: 'BRL' },
        }),
      )
      .executeTest(async (mock) => {
        sessaoDe('ana', mock.url);
        expect((await updatePreco(PRODUTO, { centavos: 16490, moeda: 'BRL' })).preco.centavos).toBe(
          16490,
        );
      });
  });
});
