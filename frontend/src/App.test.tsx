import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse, type JsonBodyType } from 'msw';
import { App } from './App';
import { createDemoAuthClient } from './auth/demo';
import { buildDemoStatus } from './mocks/handlers';
import { server } from './mocks/server';
import { makeStatus } from './test/fixtures';

function mockApi(body: JsonBodyType) {
  server.use(http.get('*/api/status', () => HttpResponse.json(body)));
}

afterEach(() => {
  vi.unstubAllEnvs();
  window.location.hash = '';
});

describe('App', () => {
  it('mostra carregamento e depois a plataforma operacional', async () => {
    mockApi(makeStatus());
    render(<App />);
    expect(screen.getByRole('heading', { level: 1, name: 'Status da plataforma' })).toBeVisible();
    expect(screen.getByRole('status')).toHaveTextContent('Carregando status da plataforma');

    expect(await screen.findByTestId('overall-status')).toHaveTextContent('Operacional');
    expect(screen.getByText('26/11/2026, 09:00:00')).toHaveAttribute(
      'datetime',
      '2026-11-26T12:00:00Z',
    );
    expect(screen.getByText('0.1.0-dia01')).toBeVisible();

    const list = screen.getByRole('list', { name: 'Componentes verificados' });
    expect(within(list).getAllByRole('listitem')).toHaveLength(5);
    const pulsar = within(list).getByRole('listitem', { name: 'pulsar' });
    expect(pulsar).toHaveTextContent('PULSAR');
    expect(pulsar).toHaveTextContent('Disponível');
    expect(pulsar).toHaveTextContent('12 ms');
    expect(pulsar).toHaveTextContent('broker saudável');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('mostra a plataforma degradada com um componente fora', async () => {
    const base = makeStatus();
    mockApi({
      ...base,
      status: 'DEGRADED',
      components: base.components.map((c) =>
        c.name === 'mongo-pedidos' ? { ...c, status: 'DOWN', latencyMs: null, details: null } : c,
      ),
    });
    render(<App />);
    expect(await screen.findByTestId('overall-status')).toHaveTextContent('Degradada');
    const card = screen.getByRole('listitem', { name: 'mongo-pedidos' });
    expect(card).toHaveTextContent('Indisponível');
    expect(card).toHaveTextContent('—');
    expect(card).toHaveClass('component--down');
  });

  it('mostra a plataforma fora do ar', async () => {
    const base = makeStatus();
    mockApi({
      ...base,
      status: 'DOWN',
      components: base.components.map((c) => ({ ...c, status: 'DOWN', latencyMs: null })),
    });
    render(<App />);
    expect(await screen.findByTestId('overall-status')).toHaveTextContent('Fora do ar');
    expect(screen.getAllByText('Indisponível')).toHaveLength(5);
  });

  it('exibe o status bruto de um componente com valor desconhecido', async () => {
    const base = makeStatus();
    mockApi({ ...base, components: [{ ...base.components[0], status: 'STARTING' }] });
    render(<App />);
    expect(await screen.findByRole('listitem', { name: 'mongo-tenants' })).toHaveTextContent(
      'STARTING',
    );
  });

  it('explica como subir o ambiente quando a API está inacessível', async () => {
    server.use(http.get('*/api/status', () => HttpResponse.error()));
    render(<App />);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('API inacessível.');
    expect(alert).toHaveTextContent('Não foi possível conectar à API.');
    expect(alert).toHaveTextContent('docker compose up -d');
    expect(alert).toHaveTextContent('VITE_DEMO=true npm run dev');
    expect(within(alert).getByRole('link', { name: 'versão publicada' })).toHaveAttribute(
      'href',
      'https://daniloeng.github.io/plataforma-multitenant/',
    );
    expect(screen.queryByTestId('overall-status')).not.toBeInTheDocument();
  });

  it('mostra o código HTTP quando a API responde 500', async () => {
    server.use(http.get('*/api/status', () => new HttpResponse(null, { status: 500 })));
    render(<App />);
    expect(await screen.findByRole('alert')).toHaveTextContent('A API respondeu com HTTP 500.');
  });

  it('atualiza ao clicar em "Atualizar agora" e mantém dados antigos em caso de falha', async () => {
    const user = userEvent.setup();
    mockApi(makeStatus());
    render(<App />);
    expect(await screen.findByTestId('overall-status')).toHaveTextContent('Operacional');

    mockApi(makeStatus({ status: 'DEGRADED', version: '0.1.1' }));
    await user.click(screen.getByRole('button', { name: 'Atualizar agora' }));
    expect(await screen.findByText('0.1.1')).toBeVisible();
    expect(screen.getByTestId('overall-status')).toHaveTextContent('Degradada');

    server.use(http.get('*/api/status', () => new HttpResponse(null, { status: 500 })));
    await user.click(screen.getByRole('button', { name: 'Atualizar agora' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Exibindo os últimos dados recebidos.');
    expect(screen.getByText('0.1.1')).toBeVisible();
  });

  it('desabilita o botão enquanto atualiza', async () => {
    const user = userEvent.setup();
    mockApi(makeStatus());
    render(<App />);
    await screen.findByTestId('overall-status');

    let release: () => void = () => {};
    server.use(
      http.get('*/api/status', async () => {
        await new Promise<void>((r) => (release = r));
        return HttpResponse.json(makeStatus());
      }),
    );
    await user.click(screen.getByRole('button', { name: 'Atualizar agora' }));
    expect(await screen.findByRole('button', { name: 'Atualizando…' })).toBeDisabled();
    release();
    expect(await screen.findByRole('button', { name: 'Atualizar agora' })).toBeEnabled();
  });

  it('mostra métricas por serviço e o painel de alertas (Dia 10)', async () => {
    mockApi(buildDemoStatus(() => 0, new Date('2026-11-26T12:00:00Z')) as unknown as JsonBodyType);
    render(<App />);
    await screen.findByTestId('overall-status');

    const alertas = screen.getByRole('region', { name: 'Alertas' });
    expect(within(alertas).getByRole('list', { name: 'Alertas ativos' })).toHaveTextContent(
      'pagamentos-service: 1,4% de erros 5xx, acima de 1%',
    );

    const pagamentos = screen.getByRole('listitem', { name: 'pagamentos-service' });
    expect(within(pagamentos).getByText('Requisições')).toBeVisible();
    expect(pagamentos).toHaveTextContent('1.352 consumidos · 3 falhas');
    expect(pagamentos.querySelector('.metrica--atencao')).not.toBeNull();

    const gateway = screen.getByRole('listitem', { name: 'gateway' });
    expect(within(gateway).queryByText('Outbox')).not.toBeInTheDocument();
    expect(within(gateway).queryByText('Eventos')).not.toBeInTheDocument();

    const pulsar = screen.getByRole('listitem', { name: 'pulsar' });
    expect(within(pulsar).queryByText('Requisições')).not.toBeInTheDocument();
  });

  it('mostra onde a plataforma roda quando a API informa o runtime (Dia 11)', async () => {
    mockApi(buildDemoStatus(() => 0, new Date('2026-11-26T12:00:00Z')) as unknown as JsonBodyType);
    render(<App />);
    await screen.findByTestId('overall-status');
    expect(screen.getByText('0.1.0-mvp1')).toBeVisible();
    expect(screen.getByRole('group', { name: 'Ambiente de execução' })).toHaveTextContent(
      'Kubernetes, namespace plataforma, pod status-service-7c9d8-xk2lp',
    );
  });

  it('não mostra o ambiente de execução quando a API não traz runtime', async () => {
    mockApi(makeStatus());
    render(<App />);
    await screen.findByTestId('overall-status');
    expect(screen.queryByRole('group', { name: 'Ambiente de execução' })).not.toBeInTheDocument();
  });

  it('renderiza roadmap e progresso', async () => {
    mockApi(makeStatus());
    render(<App />);
    await screen.findByTestId('overall-status');
    expect(screen.getByRole('heading', { name: 'Microsserviços' })).toBeVisible();
    expect(screen.getByRole('heading', { name: 'Progresso' })).toBeVisible();
    expect(screen.getByText('Dia 12 de 22')).toBeVisible();
  });

  it('mostra o selo de demo apenas no modo demo', async () => {
    mockApi(makeStatus());
    const { unmount } = render(<App />);
    await screen.findByTestId('overall-status');
    expect(screen.queryByText('Modo demo (API simulada)')).not.toBeInTheDocument();
    unmount();

    vi.stubEnv('VITE_DEMO', 'true');
    render(<App />);
    await screen.findByTestId('overall-status');
    expect(screen.getByText('Modo demo (API simulada)')).toBeVisible();
  });

  it('abre a página Qualidade com a estratégia de testes do repositório', async () => {
    const user = userEvent.setup();
    mockApi(makeStatus());
    render(<App />);
    await screen.findByTestId('overall-status');
    const nav = screen.getByRole('navigation', { name: 'Páginas' });
    const qualidade = within(nav).getByRole('link', { name: 'Qualidade' });
    expect(qualidade).toHaveAttribute('href', '#/qualidade');

    await user.click(qualidade);
    expect(await screen.findByRole('heading', { level: 1, name: 'Qualidade' })).toBeVisible();
    expect(document.title).toBe('Qualidade');
    expect(screen.getByRole('heading', { name: 'Análise de riscos' })).toBeVisible();
    expect(screen.getByRole('listitem', { name: /^R01: Um tenant lê ou altera/ })).toBeVisible();
    expect(screen.getByText(/lida em build time de docs\/qualidade/)).toBeVisible();
  });

  it('navega entre Status e Arquitetura pelas abas (roteamento por hash)', async () => {
    const user = userEvent.setup();
    mockApi(makeStatus());
    render(<App />);
    await screen.findByTestId('overall-status');
    const nav = screen.getByRole('navigation', { name: 'Páginas' });
    const status = within(nav).getByRole('link', { name: 'Status' });
    const arquitetura = within(nav).getByRole('link', { name: 'Arquitetura' });
    expect(status).toHaveAttribute('href', '#/');
    expect(status).toHaveAttribute('aria-current', 'page');
    expect(arquitetura).toHaveAttribute('href', '#/arquitetura');
    expect(arquitetura).not.toHaveAttribute('aria-current');
    expect(document.title).toBe('Status da plataforma');

    await user.click(arquitetura);
    expect(await screen.findByRole('heading', { level: 1, name: 'Arquitetura' })).toBeVisible();
    expect(window.location.hash).toBe('#/arquitetura');
    expect(arquitetura).toHaveAttribute('aria-current', 'page');
    expect(document.title).toBe('Arquitetura');
    expect(screen.getByRole('heading', { name: 'Catálogo de eventos' })).toBeVisible();
    // O catálogo vem dos schemas Avro reais de libs/contracts.
    expect(screen.getByRole('listitem', { name: 'pedido.criado' })).toBeVisible();
    expect(screen.queryByTestId('overall-status')).not.toBeInTheDocument();
    expect(screen.getByText(/gerado em build time/)).toBeVisible();

    await user.click(status);
    expect(await screen.findByTestId('overall-status')).toHaveTextContent('Operacional');
    expect(screen.getByRole('heading', { level: 1, name: 'Status da plataforma' })).toBeVisible();
  });

  it('abre direto na Arquitetura quando a URL já tem #/arquitetura', async () => {
    window.location.hash = '#/arquitetura';
    render(<App />);
    expect(screen.getByRole('heading', { level: 1, name: 'Arquitetura' })).toBeVisible();
    expect(screen.getByRole('region', { name: 'Matriz produtor × consumidor' })).toBeVisible();
    // Os diagramas reais de docs/ terminam de renderizar (Mermaid mockado).
    await waitFor(() => expect(screen.queryByText('Carregando diagrama…')).not.toBeInTheDocument());
  });

  it('exibe o tenant-service (type SERVICE) entre os componentes', async () => {
    const base = makeStatus();
    mockApi({
      ...base,
      components: [
        ...base.components,
        {
          name: 'tenant-service',
          type: 'SERVICE',
          status: 'UP',
          latencyMs: 7,
          details: 'readiness UP',
        },
      ],
    });
    render(<App />);
    const card = await screen.findByRole('listitem', { name: 'tenant-service' });
    expect(card).toHaveTextContent('SERVICE');
    expect(card).toHaveTextContent('Disponível');
    expect(card).toHaveTextContent('7 ms');
    expect(card).toHaveTextContent('readiness UP');
    expect(card).toHaveClass('component--up');
  });

  it('navega para a aba Tenants, entra como admin (demo) e cria um tenant', async () => {
    const user = userEvent.setup();
    mockApi(makeStatus());
    render(<App authClient={createDemoAuthClient()} />);
    await screen.findByTestId('overall-status');
    const nav = screen.getByRole('navigation', { name: 'Páginas' });
    expect(
      within(nav)
        .getAllByRole('link')
        .map((a) => a.textContent),
    ).toEqual([
      'Status',
      'Tenants',
      'Produtos',
      'Pedidos',
      'Pagamentos',
      'Arquitetura',
      'Qualidade',
      'Minha conta',
    ]);
    const tenants = within(nav).getByRole('link', { name: 'Tenants' });
    expect(tenants).toHaveAttribute('href', '#/tenants');

    await user.click(tenants);
    expect(await screen.findByRole('heading', { level: 1, name: 'Tenants' })).toBeVisible();
    expect(window.location.hash).toBe('#/tenants');
    expect(tenants).toHaveAttribute('aria-current', 'page');
    expect(document.title).toBe('Tenants');
    expect(screen.getByText(/Dados do tenant-service/)).toBeVisible();
    expect(screen.queryByTestId('overall-status')).not.toBeInTheDocument();

    // Sem login, a página convida a entrar; no modo demo, com os usuários de demonstração.
    expect(screen.getByRole('heading', { name: 'Entre para continuar' })).toBeVisible();
    await user.click(
      screen.getByRole('button', { name: /Entrar como Administradora da plataforma/ }),
    );

    const table = await screen.findByRole('table', { name: 'Tenants cadastrados' });
    expect(within(table).getByRole('row', { name: 'metalurgica-serra-azul' })).toBeVisible();

    const form = screen.getByRole('form', { name: 'Novo tenant' });
    await user.type(within(form).getByLabelText('Id'), 'textil-norte');
    await user.type(within(form).getByLabelText('Nome'), 'Têxtil Norte');
    await user.click(within(form).getByRole('button', { name: 'Criar tenant' }));
    expect(await within(form).findByText('Tenant textil-norte criado.')).toBeVisible();
    expect(within(table).getAllByRole('row')[1]).toHaveAccessibleName('textil-norte');
  });

  it('abre direto em Tenants quando a URL já tem #/tenants e pede login no Keycloak', async () => {
    window.location.hash = '#/tenants';
    render(<App />);
    expect(screen.getByRole('heading', { level: 1, name: 'Tenants' })).toBeVisible();
    expect(await screen.findByRole('button', { name: 'Entrar com o Keycloak' })).toBeVisible();
    expect(screen.getByRole('button', { name: 'Entrar' })).toBeVisible();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });
});
