import { describe, expect, it } from 'vitest';
import type { EventDefinition } from '../architecture/catalog';
import {
  coberturaDosEventos,
  parsePact,
  parsePacts,
  servicoDoContexto,
  totaisDeEventos,
} from './contratos';
import { PACTS } from './sources';

const http = JSON.stringify({
  consumer: { name: 'frontend' },
  provider: { name: 'pedidos-service' },
  interactions: [
    { description: 'a criação de um pedido', providerStates: [{ name: 'produto ativo' }] },
    { description: 'a consulta de um pedido' },
    { sem: 'descrição' },
  ],
});

const mensagens = JSON.stringify({
  consumer: { name: 'pagamentos-service' },
  provider: { name: 'pedidos-service' },
  interactions: [{ description: 'pedido.criado', type: 'Asynchronous/Messages' }],
});

function evento(nome: string, produtor: string, consumidores: string[]): EventDefinition {
  return {
    name: nome,
    namespace: 'x',
    event: nome,
    topic: `persistent://plataforma/${produtor}/${nome}.v1`,
    producer: produtor,
    consumers: consumidores,
    doc: '',
    file: '',
    fields: [],
    metadata: [],
  };
}

describe('parsePact', () => {
  it('lê consumidor, provedor, tipo e interações com os estados', () => {
    expect(parsePact('../../../pacts/frontend-pedidos-service.json', http)).toEqual({
      consumidor: 'frontend',
      provedor: 'pedidos-service',
      tipo: 'http',
      arquivo: 'frontend-pedidos-service.json',
      interacoes: [
        { descricao: 'a criação de um pedido', estados: ['produto ativo'] },
        { descricao: 'a consulta de um pedido', estados: [] },
      ],
    });
    expect(parsePact('m.json', mensagens)?.tipo).toBe('mensagem');
  });

  it('recusa o que não é pact', () => {
    expect(parsePact('a.json', '{')).toBeNull();
    expect(parsePact('a.json', '[]')).toBeNull();
    expect(parsePact('a.json', JSON.stringify({ consumer: { name: 'a' } }))).toBeNull();
    expect(
      parsePact(
        'a.json',
        JSON.stringify({ consumer: { name: '' }, provider: { name: 'b' }, interactions: [] }),
      ),
    ).toBeNull();
  });

  it('ordena por consumidor e provedor e descarta inválidos', () => {
    const pacts = parsePacts({ 'b.json': mensagens, 'a.json': http, 'c.json': 'x' });
    expect(pacts.map((p) => p.consumidor)).toEqual(['frontend', 'pagamentos-service']);
  });
});

describe('cobertura dos eventos', () => {
  it('traduz o contexto do .avsc no nome do serviço do pact', () => {
    expect(servicoDoContexto('tenants')).toBe('tenant-service');
    expect(servicoDoContexto('pedidos')).toBe('pedidos-service');
    expect(servicoDoContexto('gateway')).toBe('gateway');
  });

  it('marca cada consumidor declarado com ou sem pact de mensagem', () => {
    const pacts = parsePacts({ 'a.json': http, 'b.json': mensagens });
    const cobertura = coberturaDosEventos(
      [
        evento('pedido.criado', 'pedidos', ['pagamentos', 'gateway']),
        evento('pedido.confirmado', 'pedidos', []),
      ],
      pacts,
    );
    expect(cobertura[0]?.consumidores).toEqual([
      { nome: 'pagamentos-service', comPact: true },
      { nome: 'gateway', comPact: false },
    ]);
    expect(totaisDeEventos(cobertura)).toEqual({ cobertos: 1, declarados: 2 });
  });

  it('os pacts versionados no repositório são lidos', () => {
    expect(PACTS.some((p) => p.consumidor === 'frontend' && p.tipo === 'http')).toBe(true);
    expect(PACTS.some((p) => p.tipo === 'mensagem')).toBe(true);
  });
});
