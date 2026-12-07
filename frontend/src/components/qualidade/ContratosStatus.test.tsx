import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { CoberturaEvento, PactResumo } from '../../qualidade/contratos';
import { ContratosStatus } from './ContratosStatus';

const PACTS: PactResumo[] = [
  {
    consumidor: 'frontend',
    provedor: 'pedidos-service',
    tipo: 'http',
    arquivo: 'frontend-pedidos-service.json',
    interacoes: [
      { descricao: 'a criação de um pedido', estados: ['produto ativo'] },
      { descricao: 'a consulta de um pedido', estados: [] },
    ],
  },
  {
    consumidor: 'pagamentos-service',
    provedor: 'pedidos-service',
    tipo: 'mensagem',
    arquivo: 'pagamentos-service-pedidos-service.json',
    interacoes: [{ descricao: 'pedido.criado', estados: [] }],
  },
];

const EVENTOS: CoberturaEvento[] = [
  {
    evento: 'pedido.criado',
    topico: 't',
    produtor: 'pedidos-service',
    consumidores: [
      { nome: 'pagamentos-service', comPact: true },
      { nome: 'gateway', comPact: false },
    ],
  },
  { evento: 'pedido.confirmado', topico: 't2', produtor: 'pedidos-service', consumidores: [] },
];

describe('ContratosStatus', () => {
  it('lista os pacts com tipo e interações', () => {
    render(<ContratosStatus pacts={PACTS} eventos={EVENTOS} />);
    const tabela = screen.getByRole('region', { name: 'Pacts' });
    expect(within(tabela).getByText('API HTTP')).toBeInTheDocument();
    expect(within(tabela).getByText('Eventos Pulsar')).toBeInTheDocument();
    expect(within(tabela).getByText(/dado que produto ativo/)).toBeInTheDocument();
    expect(screen.getByText(/pares evento → consumidor/)).toHaveTextContent('1 de 2');
  });

  it('mostra quem consome cada evento com ou sem pact e as lacunas', () => {
    render(<ContratosStatus pacts={PACTS} eventos={EVENTOS} />);
    const tabela = screen.getByRole('region', { name: 'Eventos e consumidores' });
    expect(within(tabela).getByText('pagamentos-service: com pact')).toBeInTheDocument();
    expect(within(tabela).getByText('gateway: sem pact')).toBeInTheDocument();
    expect(within(tabela).getByText('nenhum')).toBeInTheDocument();
    expect(screen.getByText(/Sem pact ainda: pedido.criado → gateway/)).toBeInTheDocument();
  });

  it('sem pacts nem lacunas, avisa e omite a nota', () => {
    render(<ContratosStatus pacts={[]} eventos={[EVENTOS[1]!]} />);
    expect(screen.getByText('Nenhum pact versionado ainda.')).toBeInTheDocument();
    expect(screen.queryByText(/Sem pact ainda/)).not.toBeInTheDocument();
  });
});
