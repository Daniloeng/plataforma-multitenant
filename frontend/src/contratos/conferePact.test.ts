import { describe, expect, it } from 'vitest';
import { confereCorpo, conferir, type Interacao } from './conferePact';

const tipo = { matchers: [{ match: 'type' }] };

describe('confereCorpo', () => {
  it('aceita campos a mais e exige igualdade sem regra', () => {
    expect(confereCorpo({ a: 1 }, { a: 1, b: 2 })).toEqual([]);
    expect(confereCorpo({ a: 1 }, { a: 2 })).toEqual(['$.a: 2 em vez de 1']);
    expect(confereCorpo({ a: 1 }, {})).toEqual(['$.a: ausente']);
  });

  it('aplica type, integer, number, boolean e regex', () => {
    const regras = {
      '$.n': tipo,
      '$.i': { matchers: [{ match: 'integer' }] },
      '$.d': { matchers: [{ match: 'decimal' }] },
      '$.b': { matchers: [{ match: 'boolean' }] },
      '$.s': { matchers: [{ match: 'regex', regex: '^A+$' }] },
      '$.x': { matchers: [{ match: 'desconhecida' }] },
    };
    const esperado = { n: 'x', i: 1, d: 1.5, b: true, s: 'A', x: 0 };
    expect(
      confereCorpo(esperado, { n: 'y', i: 7, d: 2, b: false, s: 'AAA', x: 0 }, regras),
    ).toEqual(['$.x: 0 não atende à regra desconhecida']);
    expect(
      confereCorpo(esperado, { n: 1, i: 1.5, d: 'a', b: 1, s: 'B', x: 0 }, regras),
    ).toHaveLength(6);
  });

  it('confere cada item de eachLike pelo modelo e o mínimo de itens', () => {
    const regras = { '$.itens': { matchers: [{ match: 'type', min: 1 }] } };
    const esperado = { itens: [{ id: 'a', n: 1 }] };
    expect(
      confereCorpo(
        esperado,
        {
          itens: [
            { id: 'b', n: 2 },
            { id: 'c', n: 3 },
          ],
        },
        regras,
      ),
    ).toEqual([]);
    expect(confereCorpo(esperado, { itens: [] }, regras)).toEqual([
      '$.itens: lista com menos de 1 itens',
    ]);
    expect(confereCorpo(esperado, { itens: [{ id: 1, n: 2 }] }, regras)).toEqual([
      '$.itens[0].id: tipo number em vez de string',
    ]);
  });

  it('sem regra, listas precisam ter o mesmo tamanho', () => {
    expect(confereCorpo([1, 2], [1, 2])).toEqual([]);
    expect(confereCorpo([1, 2], [1])).toEqual(['$: tamanho da lista difere']);
    expect(confereCorpo([1], { a: 1 })).toEqual(['$: esperava uma lista']);
    expect(confereCorpo({ a: 1 }, [1])).toEqual(['$: esperava um objeto']);
    expect(confereCorpo({ a: 1 }, null)).toEqual(['$: esperava um objeto']);
    expect(confereCorpo({ a: null }, { a: null })).toEqual([]);
  });
});

describe('conferir', () => {
  const interacao: Interacao = {
    description: 'x',
    request: { method: 'GET', path: '/x' },
    response: {
      status: 200,
      headers: { 'Content-Type': ['application/json'], 'X-Fixo': ['1'] },
      body: { content: { a: 1 } },
      matchingRules: {
        header: { 'Content-Type': { matchers: [{ match: 'regex', regex: '^application/json' }] } },
      },
    },
  };

  it('aprova a resposta que cumpre o contrato', () => {
    const cabecalhos = new Headers({
      'Content-Type': 'application/json;charset=UTF-8',
      'X-Fixo': '1',
    });
    expect(conferir(interacao, 200, cabecalhos, { a: 1 })).toEqual([]);
  });

  it('lista status, cabeçalhos e corpo divergentes', () => {
    expect(
      conferir(interacao, 404, new Headers({ 'Content-Type': 'text/plain' }), { a: 2 }),
    ).toEqual([
      'status 404 em vez de 200',
      'cabeçalho Content-Type: "text/plain"',
      'cabeçalho X-Fixo: ""',
      '$.a: 2 em vez de 1',
    ]);
  });

  it('ignora o corpo quando o pact não define um', () => {
    const semCorpo = { ...interacao, response: { status: 204 } };
    expect(conferir(semCorpo, 204, new Headers(), undefined)).toEqual([]);
  });
});
