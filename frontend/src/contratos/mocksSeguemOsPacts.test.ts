// Os mocks do modo demo (MSW) seguem os contratos? Cada interação dos pacts do frontend é
// repetida contra os handlers do MSW: mesmo status, Content-Type e corpo dentro das regras do
// pact. Assim a demo do GitHub Pages não se afasta da API real sem o CI perceber (risco R16).
import { describe, expect, it } from 'vitest';
import { conferir, type Interacao, type Pact } from './conferePact';

const PACTS = import.meta.glob<Pact>('../../../pacts/frontend-*.json', {
  eager: true,
  import: 'default',
});

const CASOS: [string, string, Interacao][] = Object.values(PACTS).flatMap((pact) =>
  pact.interactions.map((i): [string, string, Interacao] => [pact.provider.name, i.description, i]),
);

async function responder(interacao: Interacao): Promise<Response> {
  const { method, path, query, headers, body } = interacao.request;
  const url = new URL(path, window.location.origin);
  for (const [nome, valores] of Object.entries(query ?? {})) {
    for (const valor of valores) url.searchParams.append(nome, valor);
  }
  const cabecalhos = new Headers();
  for (const [nome, valores] of Object.entries(headers ?? {}))
    cabecalhos.set(nome, valores.join(', '));
  return fetch(url, {
    method,
    headers: cabecalhos,
    body: body === undefined ? undefined : JSON.stringify(body.content),
  });
}

describe('mocks do modo demo seguem os pacts do frontend', () => {
  it('há pacts do frontend para os quatro serviços de negócio', () => {
    expect(new Set(CASOS.map(([provedor]) => provedor))).toEqual(
      new Set(['catalogo-service', 'pedidos-service', 'pagamentos-service', 'tenant-service']),
    );
  });

  it.each(CASOS)('%s: %s', async (_provedor, _descricao, interacao) => {
    const resposta = await responder(interacao);
    const corpo: unknown = resposta.status === 204 ? undefined : await resposta.json();
    expect(conferir(interacao, resposta.status, resposta.headers, corpo)).toEqual([]);
  });
});
