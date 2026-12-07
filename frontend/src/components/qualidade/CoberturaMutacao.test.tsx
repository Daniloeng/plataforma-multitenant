import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { parseMedicoes } from '../../qualidade/estrategia';
import { CoberturaMutacao } from './CoberturaMutacao';

const MEDICOES = parseMedicoes(
  JSON.stringify({
    geradoEm: '2026-12-07T18:00:00Z',
    commit: 'abcdef1234567890',
    modulos: [
      { modulo: 'frontend', cobertura: { linhas: 99.8, ramos: 97.8 } },
      {
        modulo: 'libs/platform-spring',
        cobertura: { linhas: 88.3, ramos: 70 },
        mutacao: {
          score: 23.4,
          forca: 80,
          total: 481,
          mortos: 112,
          sobreviventes: 28,
          semCobertura: 341,
          exemplos: [
            {
              classe: 'br.dev.plataforma.spring.outbox.OutboxRelay',
              metodo: 'runCycle',
              linha: 42,
              mutador: 'NegateConditionalsMutator',
              descricao: 'negated conditional',
              status: 'SURVIVED',
            },
            {
              classe: 'br.dev.plataforma.spring.X',
              metodo: 'y',
              linha: 7,
              mutador: 'MutadorDesconhecido',
              descricao: 'descrição do PIT',
              status: 'NO_COVERAGE',
            },
          ],
        },
      },
      {
        modulo: 'services/pagamentos-service',
        cobertura: { linhas: 99.1, ramos: 90 },
        mutacao: {
          score: 100,
          forca: 100,
          total: 96,
          mortos: 96,
          sobreviventes: 0,
          semCobertura: 0,
        },
      },
      { modulo: 'services/gateway', cobertura: { linhas: 70 } },
    ],
  }),
);

describe('CoberturaMutacao', () => {
  it('mostra linhas, ramos, mutation score e força por módulo', () => {
    render(<CoberturaMutacao medicoes={MEDICOES} />);
    const linhas = within(
      screen.getByRole('region', { name: 'Cobertura e mutação por módulo' }),
    ).getAllByRole('row');
    expect(linhas[1]).toHaveTextContent('frontend99,8%97,8%———');
    expect(linhas[2]).toHaveTextContent('libs/platform-spring88,3%70%23,4%80%112 de 481');
    expect(linhas[3]).toHaveTextContent('services/pagamentos-service99,1%90%100%100%96 de 96');
    expect(linhas[4]).toHaveTextContent('services/gateway70%———');
    expect(screen.getByText(/Medido em 2026-12-07 18:00:00 UTC no commit/)).toBeVisible();
    expect(screen.getByRole('link', { name: 'abcdef1' })).toHaveAttribute(
      'href',
      'https://github.com/Daniloeng/plataforma-multitenant/commit/abcdef1234567890',
    );
  });

  it('destaca abaixo da meta e cobertura enganosa', () => {
    const { container } = render(<CoberturaMutacao medicoes={MEDICOES} />);
    expect(screen.getByRole('note', { name: 'Cobertura enganosa' })).toHaveTextContent(
      'libs/platform-spring tem cobertura alta e mutation score bem menor',
    );
    expect(screen.getByText('Abaixo de 60%: libs/platform-spring.')).toBeVisible();
    // Barras em alerta: linhas do gateway (< 80%) e mutação do platform-spring (< 60%).
    expect(container.querySelectorAll('.medida__barra--alerta')).toHaveLength(2);
  });

  it('lista sobreviventes com o mutador explicado', async () => {
    render(<CoberturaMutacao medicoes={MEDICOES} />);
    await userEvent.click(screen.getByText(/28 sobreviventes e 341 sem cobertura/));
    const itens = screen.getAllByRole('listitem');
    expect(itens[0]).toHaveTextContent('OutboxRelay.runCycle:42 sobreviveu condição invertida');
    expect(itens[1]).toHaveTextContent('X.y:7 sem cobertura descrição do PIT');
    // Módulo sem exemplos não tem detalhes.
    expect(screen.queryByText(/pagamentos-service: 0 sobreviventes/)).not.toBeInTheDocument();
  });

  it('só com o commit diz "Medido no commit"', () => {
    render(
      <CoberturaMutacao
        medicoes={parseMedicoes(JSON.stringify({ commit: 'abc1234', modulos: [{ modulo: 'x' }] }))}
      />,
    );
    expect(screen.getByText(/catálogo\. Medido no commit/)).toBeVisible();
  });

  it('sem medições avisa que saem do CI', () => {
    const { rerender } = render(<CoberturaMutacao medicoes={null} />);
    expect(screen.getByText(/Medições ainda não geradas/)).toBeVisible();
    rerender(<CoberturaMutacao medicoes={{ modulos: [] }} />);
    expect(screen.getByText(/Medições ainda não geradas/)).toBeVisible();
  });

  it('sem data, commit, módulo abaixo da meta ou enganoso não mostra esses avisos', () => {
    render(
      <CoberturaMutacao
        medicoes={parseMedicoes(
          JSON.stringify({ modulos: [{ modulo: 'x', mutacao: { score: 90 } }] }),
        )}
      />,
    );
    expect(screen.queryByText(/Medido/)).not.toBeInTheDocument();
    expect(screen.getByText(/pedidos, pagamentos e catálogo\.$/)).toBeVisible();
    expect(screen.queryByRole('note')).not.toBeInTheDocument();
    expect(screen.queryByText(/Abaixo de 60%/)).not.toBeInTheDocument();
  });
});
