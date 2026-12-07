import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { parseDefinitionOfDone, parseEstrategia, parseInventario } from '../qualidade/estrategia';
import { QualidadePage } from './QualidadePage';

const ESTRATEGIA = parseEstrategia(
  JSON.stringify({
    versao: '1.0',
    atualizadaEm: '2026-12-07',
    riscos: [
      {
        id: 'R01',
        titulo: 'Um tenant lê dados de outro',
        area: 'Multi-tenancy',
        causa: 'Consulta sem filtro',
        probabilidade: 2,
        impacto: 3,
        mitigacao: 'TenantQueries.scoped',
        niveis: ['integracao'],
        testes: [
          'services/c/src/test/java/br/CatalogoServiceIT.java#tenantNaoEnxergaProdutoDeOutro',
          '.github/workflows/ci.yml#Fronteira de rede',
        ],
        lacuna: 'Falta suíte parametrizada',
        dia: 15,
      },
      {
        id: 'R07',
        titulo: 'Pedido com preço errado',
        area: 'Pedidos',
        causa: 'Preço do corpo',
        probabilidade: 1,
        impacto: 2,
        mitigacao: 'Preço da cópia local',
        testes: ['services/p/src/test/java/br/PedidoServiceTest.java'],
      },
      {
        id: 'R15',
        titulo: 'Vulnerabilidade em dependência',
        area: 'Segurança',
        causa: 'CVE',
        probabilidade: 2,
        impacto: 2,
        mitigacao: 'Versões fixadas',
        testes: [],
        lacuna: 'Sem varredura',
      },
    ],
    criterios: [
      {
        id: 'C04',
        criterio: 'Contratos',
        limite: 'Todos verificados',
        bloqueante: true,
        evidencia: 'Pact',
        dia: 14,
        situacao: 'parcial',
      },
      {
        id: 'C12',
        criterio: 'Operabilidade',
        limite: 'Runbooks prontos',
        bloqueante: false,
        evidencia: 'Checklist',
        dia: 10,
        situacao: 'atendido',
      },
      {
        id: 'C09',
        criterio: 'Rollback',
        limite: 'Menos de 10 min',
        bloqueante: true,
        evidencia: 'Registro',
        situacao: 'pendente',
      },
    ],
    cronograma: [
      { dia: 11, tema: 'MVP1', entrega: 'Kubernetes' },
      { dia: 12, tema: 'Estratégia', entrega: 'Plano e riscos' },
      { dia: 13, tema: 'Mutação', entrega: 'PIT' },
    ],
  }),
);

const INVENTARIO = parseInventario(
  JSON.stringify({
    niveis: { unitario: 300, componente: 200, integracao: 60, contrato: 30, e2e: 16 },
    modulos: [
      { modulo: 'services/catalogo-service', unitario: 0, integracao: 7 },
      { modulo: 'services/pedidos-service', unitario: 16, integracao: 12 },
    ],
    e2e: [{ job: 'compose', passos: ['Conferir /api/status pelo gateway'] }],
  }),
);

const DOD = parseDefinitionOfDone(
  '## Pull request\n- [ ] CI verde (CI)\n- [ ] Revisão do arquiteto\n',
);

function renderizar(props: Partial<Parameters<typeof QualidadePage>[0]> = {}) {
  return render(
    <QualidadePage
      estrategia={ESTRATEGIA}
      inventario={INVENTARIO}
      definitionOfDone={DOD}
      medicoes={null}
      diaAtual={12}
      {...props}
    />,
  );
}

describe('QualidadePage', () => {
  it('resume testes, riscos e critérios', () => {
    renderizar();
    const resumo = screen.getByRole('heading', { name: 'Resumo' }).parentElement!;
    expect(resumo).toHaveTextContent('Testes automatizados606');
    expect(resumo).toHaveTextContent('Riscos de prioridade alta1 de 3');
    expect(resumo).toHaveTextContent('Riscos com lacuna aberta2');
    expect(resumo).toHaveTextContent('Critérios go/no-go atendidos1 de 3');
    expect(screen.getByText(/versão 1.0, atualizada em 2026-12-07/)).toBeVisible();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('desenha a pirâmide e aponta módulo com pirâmide invertida', async () => {
    renderizar();
    const niveis = screen.getByRole('list', { name: 'Testes por nível' });
    expect(
      within(niveis)
        .getAllByRole('listitem')
        .map((li) => li.getAttribute('aria-label')),
    ).toEqual(['Ponta a ponta: 16', 'Integração: 60', 'Componente: 200', 'Unitário: 300']);
    expect(screen.getByRole('note')).toHaveTextContent(
      'Pirâmide invertida: services/catalogo-service tem mais testes de integração do que unitários.',
    );
    const tabela = screen.getByRole('region', { name: 'Testes por módulo' });
    const linhas = within(tabela).getAllByRole('row');
    expect(linhas[1]).toHaveTextContent('services/catalogo-service——7—7');
    expect(linhas[1]).toHaveAttribute('data-invertida', 'true');
    expect(linhas[2]).not.toHaveAttribute('data-invertida');

    await userEvent.click(screen.getByText('Cenários de ponta a ponta no CI (16)'));
    expect(screen.getByText('Conferir /api/status pelo gateway')).toBeVisible();
  });

  it('põe cada risco na célula da matriz e filtra a lista', async () => {
    const user = userEvent.setup();
    renderizar();
    const matriz = screen.getByRole('region', { name: 'Matriz de riscos' });
    expect(within(matriz).getByLabelText('Probabilidade 2, impacto 3: R01')).toHaveClass(
      'matriz-riscos__celula--alta',
    );
    expect(within(matriz).getByLabelText('Probabilidade 2, impacto 2: R15')).toHaveClass(
      'matriz-riscos__celula--media',
    );
    expect(within(matriz).getByLabelText('Probabilidade 1, impacto 2: R07')).toHaveClass(
      'matriz-riscos__celula--baixa',
    );
    expect(within(matriz).getByLabelText('Probabilidade 3, impacto 3: nenhum risco')).toBeVisible();

    const lista = screen.getByRole('list', { name: 'Riscos' });
    const ids = () =>
      within(lista)
        .getAllByRole('listitem')
        .filter((li) => li.classList.contains('risco'))
        .map((li) => li.id);
    expect(ids()).toEqual(['risco-R01', 'risco-R15', 'risco-R07']);

    await user.click(screen.getByRole('button', { name: 'Prioridade alta' }));
    expect(screen.getByRole('button', { name: 'Prioridade alta' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(ids()).toEqual(['risco-R01']);

    await user.click(screen.getByRole('button', { name: 'Com lacuna' }));
    expect(ids()).toEqual(['risco-R01', 'risco-R15']);

    await user.click(screen.getByRole('button', { name: 'Todos' }));
    expect(ids()).toHaveLength(3);
  });

  it('mostra mitigação, testes com link, lacuna e risco sem teste', async () => {
    const user = userEvent.setup();
    renderizar();
    const r01 = screen.getByRole('listitem', { name: 'R01: Um tenant lê dados de outro' });
    expect(r01).toHaveTextContent('Alta · 2 × 3');
    expect(r01).toHaveTextContent('MitigaçãoTenantQueries.scoped');
    expect(r01).toHaveTextContent('Lacuna (Dia 15): Falta suíte parametrizada');
    await user.click(within(r01).getByText('2 testes que mitigam'));
    expect(
      within(r01).getByRole('link', { name: 'CatalogoServiceIT.tenantNaoEnxergaProdutoDeOutro' }),
    ).toHaveAttribute(
      'href',
      'https://github.com/Daniloeng/plataforma-multitenant/blob/main/services/c/src/test/java/br/CatalogoServiceIT.java',
    );
    expect(within(r01).getByRole('link', { name: 'CI: Fronteira de rede' })).toBeVisible();

    const r07 = screen.getByRole('listitem', { name: 'R07: Pedido com preço errado' });
    expect(within(r07).getByText('1 teste que mitigam')).toBeVisible();
    expect(r07).not.toHaveTextContent('Lacuna');

    const r15 = screen.getByRole('listitem', { name: 'R15: Vulnerabilidade em dependência' });
    expect(r15).toHaveTextContent('Nenhum teste mitiga este risco ainda.');
    expect(r15).toHaveTextContent('Lacuna: Sem varredura');
  });

  it('lista critérios go/no-go, Definition of Done e cronograma', () => {
    renderizar();
    expect(screen.getByText(/Bloqueantes atendidos hoje: 0 de 2/)).toBeVisible();
    const criterios = within(screen.getByRole('region', { name: 'Critérios' })).getAllByRole('row');
    expect(criterios[1]).toHaveTextContent('ContratosTodos verificadosSimPact14Parcial');
    expect(criterios[2]).toHaveTextContent('OperabilidadeRunbooks prontosNãoChecklist10Atendido');
    expect(criterios[3]).toHaveTextContent('RollbackMenos de 10 minSimRegistro—Pendente');

    const dod = screen.getByRole('list', { name: 'Pull request' });
    expect(
      within(dod)
        .getAllByRole('listitem')
        .map((li) => li.textContent),
    ).toEqual(['☐ CI verdeCI', '☐ Revisão do arquiteto']);

    const cronograma = screen.getByRole('list', { name: 'Cronograma de QA' });
    const dias = within(cronograma).getAllByRole('listitem');
    expect(dias[0]).toHaveTextContent('Feito');
    expect(dias[1]).toHaveAttribute('aria-current', 'step');
    expect(dias[1]).toHaveTextContent('Hoje');
    expect(dias[2]).not.toHaveTextContent(/Feito|Hoje/);
  });

  it('mostra problemas e estados vazios', () => {
    renderizar({
      estrategia: parseEstrategia('{'),
      inventario: null,
      definitionOfDone: [],
    });
    expect(screen.getByRole('alert')).toHaveTextContent('estrategia.json: JSON inválido.');
    expect(screen.getByText('Inventário de testes não encontrado.')).toBeVisible();
    expect(screen.getByText('Nenhum risco registrado.')).toBeVisible();
    expect(screen.getByText('Nenhum critério registrado.')).toBeVisible();
    expect(screen.getByText('Definition of Done não encontrada.')).toBeVisible();
    expect(screen.queryByRole('heading', { name: /Plano de testes/ })).not.toBeInTheDocument();
    expect(screen.getByText('Testes automatizados').nextSibling).toHaveTextContent('—');
  });

  it('sem módulo invertido não há aviso e sem e2e não há detalhes', () => {
    renderizar({
      inventario: parseInventario(
        JSON.stringify({
          niveis: { unitario: 1, e2e: 0 },
          modulos: [{ modulo: 'libs/x', unitario: 1, integracao: 0 }],
        }),
      ),
    });
    expect(screen.queryByRole('note')).not.toBeInTheDocument();
    expect(screen.queryByText(/Cenários de ponta a ponta/)).not.toBeInTheDocument();
  });

  it('usa as fontes reais do repositório por padrão', () => {
    render(<QualidadePage />);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Pirâmide de testes' })).toBeVisible();
    expect(screen.getByRole('region', { name: 'Cobertura e mutação por módulo' })).toBeVisible();
    expect(screen.getByRole('listitem', { name: /^R01:/ })).toBeVisible();
  });
});
