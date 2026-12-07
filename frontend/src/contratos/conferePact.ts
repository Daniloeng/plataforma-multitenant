// Confere uma resposta contra uma interação HTTP de um pact V4: status, cabeçalhos e corpo, com as
// regras de matching que o frontend usa (type, integer, decimal, number, boolean, regex e o
// mínimo de itens de eachLike). Serve para repetir os pacts contra os mocks do modo demo; quem
// verifica o serviço de verdade é o pact-jvm, no `mvn verify`.

export interface Regra {
  match: string;
  regex?: string;
  min?: number;
}

type Regras = Record<string, { matchers: Regra[] }>;

export interface Interacao {
  description: string;
  providerStates?: { name: string }[];
  request: {
    method: string;
    path: string;
    query?: Record<string, string[]>;
    headers?: Record<string, string[]>;
    body?: { content: unknown };
  };
  response: {
    status: number;
    headers?: Record<string, string[]>;
    body?: { content: unknown };
    matchingRules?: { body?: Regras; header?: Regras };
  };
}

export interface Pact {
  consumer: { name: string };
  provider: { name: string };
  interactions: Interacao[];
}

function tipoJson(valor: unknown): string {
  if (valor === null) return 'null';
  if (Array.isArray(valor)) return 'array';
  return typeof valor;
}

/** Caminho no formato das regras do pact: índices de lista viram [*]. */
function generico(caminho: string): string {
  return caminho.replace(/\[\d+\]/g, '[*]');
}

function aplica(regra: Regra, valor: unknown, esperado: unknown): boolean {
  switch (regra.match) {
    case 'type':
      return tipoJson(valor) === tipoJson(esperado);
    case 'integer':
      return Number.isInteger(valor);
    case 'decimal':
    case 'number':
      return typeof valor === 'number';
    case 'boolean':
      return typeof valor === 'boolean';
    case 'regex':
      return typeof valor === 'string' && new RegExp(regra.regex ?? '').test(valor);
    default:
      return false;
  }
}

/**
 * Compara `atual` com `esperado` a partir de `caminho`; devolve as divergências em texto. Campos a
 * mais na resposta são aceitos (o consumidor só exige o que usa). Abaixo de um `type`, valores
 * simples só precisam ter o mesmo tipo, como no Pact.
 */
export function confereCorpo(
  esperado: unknown,
  atual: unknown,
  regras: Regras = {},
  caminho = '$',
  porTipo = false,
): string[] {
  const proprias = regras[generico(caminho)]?.matchers ?? [];
  const erros: string[] = [];
  for (const regra of proprias) {
    if (regra.match === 'type' && Array.isArray(atual) && regra.min !== undefined) {
      if (atual.length < regra.min) erros.push(`${caminho}: lista com menos de ${regra.min} itens`);
    } else if (!aplica(regra, atual, esperado)) {
      erros.push(`${caminho}: ${JSON.stringify(atual)} não atende à regra ${regra.match}`);
    }
  }
  if (erros.length > 0) return erros;
  const herdaTipo = porTipo || proprias.some((r) => r.match === 'type');
  if (Array.isArray(esperado)) {
    if (!Array.isArray(atual)) return [`${caminho}: esperava uma lista`];
    const modelo = esperado[0];
    if (herdaTipo && modelo !== undefined) {
      return atual.flatMap((item, i) =>
        confereCorpo(modelo, item, regras, `${caminho}[${i}]`, herdaTipo),
      );
    }
    if (atual.length !== esperado.length) return [`${caminho}: tamanho da lista difere`];
    return esperado.flatMap((item, i) =>
      confereCorpo(item, atual[i], regras, `${caminho}[${i}]`, herdaTipo),
    );
  }
  if (typeof esperado === 'object' && esperado !== null) {
    if (typeof atual !== 'object' || atual === null || Array.isArray(atual)) {
      return [`${caminho}: esperava um objeto`];
    }
    const objeto = atual as Record<string, unknown>;
    return Object.entries(esperado).flatMap(([chave, valor]) =>
      chave in objeto
        ? confereCorpo(valor, objeto[chave], regras, `${caminho}.${chave}`, herdaTipo)
        : [`${caminho}.${chave}: ausente`],
    );
  }
  if (proprias.length > 0) return [];
  if (herdaTipo) {
    return tipoJson(atual) === tipoJson(esperado)
      ? []
      : [`${caminho}: tipo ${tipoJson(atual)} em vez de ${tipoJson(esperado)}`];
  }
  return Object.is(atual, esperado)
    ? []
    : [`${caminho}: ${JSON.stringify(atual)} em vez de ${JSON.stringify(esperado)}`];
}

/** Divergências entre a resposta e a interação (lista vazia: a resposta cumpre o contrato). */
export function conferir(
  interacao: Interacao,
  status: number,
  cabecalhos: Headers,
  corpo: unknown,
): string[] {
  const { response } = interacao;
  const erros: string[] = [];
  if (status !== response.status) erros.push(`status ${status} em vez de ${response.status}`);
  for (const [nome, valores] of Object.entries(response.headers ?? {})) {
    const atual = cabecalhos.get(nome) ?? '';
    const regras = response.matchingRules?.header?.[nome]?.matchers ?? [];
    const ok =
      regras.length > 0
        ? regras.every((r) => aplica(r, atual, valores[0]))
        : atual === valores.join(', ');
    if (!ok) erros.push(`cabeçalho ${nome}: "${atual}"`);
  }
  if (response.body !== undefined) {
    erros.push(...confereCorpo(response.body.content, corpo, response.matchingRules?.body));
  }
  return erros;
}
