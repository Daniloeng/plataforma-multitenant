// Situação dos contratos (Dia 14, ADR-0019): os pacts versionados em pacts/ e os eventos do
// catálogo Avro. Tudo é lido em build time; quem prova que os provedores cumprem os pacts é o CI
// (mvn verify), e o painel mostra o que está coberto e o que ainda é lacuna.

import type { EventDefinition } from '../architecture/catalog';

export type TipoPact = 'http' | 'mensagem';

export interface InteracaoPact {
  descricao: string;
  estados: string[];
}

export interface PactResumo {
  consumidor: string;
  provedor: string;
  tipo: TipoPact;
  interacoes: InteracaoPact[];
  /** Arquivo em pacts/, ex.: frontend-pedidos-service.json. */
  arquivo: string;
}

export interface CoberturaEvento {
  evento: string;
  topico: string;
  produtor: string;
  /** Consumidores declarados no .avsc (x-consumidores) e se cada um tem pact de mensagem. */
  consumidores: { nome: string; comPact: boolean }[];
}

function objeto(valor: unknown): Record<string, unknown> | null {
  return typeof valor === 'object' && valor !== null && !Array.isArray(valor)
    ? (valor as Record<string, unknown>)
    : null;
}

function nomeDe(valor: unknown): string | null {
  const nome = objeto(valor)?.name;
  return typeof nome === 'string' && nome.length > 0 ? nome : null;
}

/**
 * Lê um pact V4 (JSON). Devolve null se o arquivo não for um pact: sem consumidor, provedor ou
 * lista de interações.
 */
export function parsePact(arquivo: string, texto: string): PactResumo | null {
  let dados: unknown;
  try {
    dados = JSON.parse(texto);
  } catch {
    return null;
  }
  const pact = objeto(dados);
  const consumidor = nomeDe(pact?.consumer);
  const provedor = nomeDe(pact?.provider);
  const lista = pact?.interactions;
  if (!consumidor || !provedor || !Array.isArray(lista)) return null;
  const interacoes = lista.flatMap((i): InteracaoPact[] => {
    const item = objeto(i);
    if (!item || typeof item.description !== 'string') return [];
    const estados = Array.isArray(item.providerStates)
      ? item.providerStates.map(nomeDe).filter((n): n is string => n !== null)
      : [];
    return [{ descricao: item.description, estados }];
  });
  const mensagem = lista.some((i) => String(objeto(i)?.type ?? '').includes('Messages'));
  return {
    consumidor,
    provedor,
    tipo: mensagem ? 'mensagem' : 'http',
    interacoes,
    arquivo: arquivo.split('/').pop() ?? arquivo,
  };
}

/** Pacts de um conjunto de arquivos (caminho → texto), em ordem de consumidor e provedor. */
export function parsePacts(arquivos: Readonly<Record<string, string>>): PactResumo[] {
  return Object.entries(arquivos)
    .map(([caminho, texto]) => parsePact(caminho, texto))
    .filter((p): p is PactResumo => p !== null)
    .sort(
      (a, b) => a.consumidor.localeCompare(b.consumidor) || a.provedor.localeCompare(b.provedor),
    );
}

/**
 * Nome do serviço no pact a partir do contexto do .avsc (x-produtor, x-consumidores):
 * tenants → tenant-service, pedidos → pedidos-service; o gateway fica como está.
 */
export function servicoDoContexto(contexto: string): string {
  if (contexto === 'gateway') return 'gateway';
  if (contexto === 'tenants') return 'tenant-service';
  return `${contexto}-service`;
}

/** Para cada evento e cada consumidor declarado: há pact de mensagem com aquele evento? */
export function coberturaDosEventos(
  eventos: readonly EventDefinition[],
  pacts: readonly PactResumo[],
): CoberturaEvento[] {
  return eventos.map((e) => {
    const provedor = servicoDoContexto(e.producer);
    return {
      evento: e.event,
      topico: e.topic,
      produtor: provedor,
      consumidores: e.consumers.map((c) => {
        const consumidor = servicoDoContexto(c);
        const comPact = pacts.some(
          (p) =>
            p.tipo === 'mensagem' &&
            p.consumidor === consumidor &&
            p.provedor === provedor &&
            p.interacoes.some((i) => i.descricao === e.event),
        );
        return { nome: consumidor, comPact };
      }),
    };
  });
}

/** Totais para o resumo: pares consumidor-evento cobertos e declarados. */
export function totaisDeEventos(cobertura: readonly CoberturaEvento[]): {
  cobertos: number;
  declarados: number;
} {
  const pares = cobertura.flatMap((c) => c.consumidores);
  return { cobertos: pares.filter((p) => p.comPact).length, declarados: pares.length };
}
