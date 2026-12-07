import {
  coberturaEnganosa,
  matrizDeRiscos,
  parseDefinitionOfDone,
  parseEstrategia,
  parseInventario,
  parseMedicoes,
  prioridadeDe,
  testeRastreado,
} from './estrategia';
import { DEFINITION_OF_DONE, ESTRATEGIA, INVENTARIO, MEDICOES } from './sources';

const risco = (campos: Record<string, unknown> = {}) => ({
  id: 'R01',
  titulo: 'Vazamento',
  area: 'Multi-tenancy',
  causa: 'Consulta sem filtro',
  probabilidade: 2,
  impacto: 3,
  mitigacao: 'TenantQueries.scoped',
  niveis: ['integracao', 'fumaca'],
  testes: ['services/x/src/test/java/br/AIT.java#isolaTenant'],
  lacuna: 'Falta suíte',
  dia: 15,
  ...campos,
});

describe('prioridadeDe', () => {
  it.each([
    [9, 'alta'],
    [6, 'alta'],
    [4, 'media'],
    [3, 'media'],
    [2, 'baixa'],
    [1, 'baixa'],
  ])('%i pontos é prioridade %s', (pontos, esperado) => {
    expect(prioridadeDe(pontos)).toBe(esperado);
  });
});

describe('testeRastreado', () => {
  it('mostra Classe.método e aponta para o arquivo no GitHub', () => {
    expect(testeRastreado('services/p/src/test/java/br/PedidosIT.java#criaPedido')).toEqual({
      ref: 'services/p/src/test/java/br/PedidosIT.java#criaPedido',
      rotulo: 'PedidosIT.criaPedido',
      url: 'https://github.com/Daniloeng/plataforma-multitenant/blob/main/services/p/src/test/java/br/PedidosIT.java',
    });
  });

  it('sem método mostra só a classe; teste do frontend perde o .test', () => {
    expect(testeRastreado('libs/c/src/test/java/SchemaTest.java').rotulo).toBe('SchemaTest');
    expect(testeRastreado('frontend/src/mocks/handlers.test.ts').rotulo).toBe('handlers');
  });

  it('passo do CI vira "CI: nome do passo"', () => {
    expect(testeRastreado('.github/workflows/ci.yml#Pedidos pelo gateway').rotulo).toBe(
      'CI: Pedidos pelo gateway',
    );
    expect(testeRastreado('.github/workflows/ci.yml').rotulo).toBe('CI: ci');
    expect(testeRastreado('.github/workflows/ci.yml#Passo #2').rotulo).toBe('CI: Passo #2');
  });
});

describe('parseEstrategia', () => {
  it('lê riscos com pontos e prioridade, ignorando nível desconhecido', () => {
    const e = parseEstrategia(
      JSON.stringify({ versao: '1.0', atualizadaEm: '2026-12-07', riscos: [risco()] }),
    );
    expect(e.problemas).toEqual([]);
    expect(e.versao).toBe('1.0');
    expect(e.riscos[0]).toMatchObject({
      id: 'R01',
      pontos: 6,
      prioridade: 'alta',
      niveis: ['integracao'],
      lacuna: 'Falta suíte',
      dia: 15,
    });
    expect(e.riscos[0]!.testes[0]!.rotulo).toBe('AIT.isolaTenant');
  });

  it('ordena por pontos e depois por id', () => {
    const e = parseEstrategia(
      JSON.stringify({
        riscos: [
          risco({ id: 'R03', probabilidade: 1, impacto: 1 }),
          risco({ id: 'R02', probabilidade: 3, impacto: 3 }),
          risco({ id: 'R01', probabilidade: 1, impacto: 1 }),
        ],
      }),
    );
    expect(e.riscos.map((r) => r.id)).toEqual(['R02', 'R01', 'R03']);
  });

  it('relata e ignora riscos inválidos', () => {
    const e = parseEstrategia(
      JSON.stringify({ riscos: [{ titulo: 'sem id' }, risco({ impacto: 5 }), 'texto'] }),
    );
    expect(e.riscos).toEqual([]);
    expect(e.problemas).toEqual([
      'Risco sem id ou título ignorado.',
      'R01: probabilidade e impacto devem ser 1, 2 ou 3.',
      'Risco sem id ou título ignorado.',
    ]);
  });

  it('lê critérios e cronograma com valores padrão', () => {
    const e = parseEstrategia(
      JSON.stringify({
        riscos: [],
        criterios: [
          { id: 'C01', criterio: 'Contratos', bloqueante: true, situacao: 'parcial', dia: 14 },
          { id: 'C02', criterio: 'Rollback', situacao: 'inventada' },
          { criterio: 'sem id' },
        ],
        cronograma: [{ dia: 12, tema: 'Estratégia', entrega: 'Plano' }, { tema: 'sem dia' }, 3],
      }),
    );
    expect(e.criterios).toEqual([
      expect.objectContaining({ id: 'C01', bloqueante: true, situacao: 'parcial', dia: 14 }),
      expect.objectContaining({ id: 'C02', bloqueante: false, situacao: 'pendente', dia: 0 }),
    ]);
    expect(e.cronograma).toEqual([{ dia: 12, tema: 'Estratégia', entrega: 'Plano' }]);
    expect(e.versao).toBe('—');
  });

  it('arquivo ausente ou JSON inválido vira problema', () => {
    expect(parseEstrategia(undefined).problemas).toEqual(['estrategia.json não encontrado.']);
    expect(parseEstrategia('{').problemas).toEqual(['estrategia.json: JSON inválido.']);
    expect(parseEstrategia('[]').riscos).toEqual([]);
  });
});

describe('parseInventario', () => {
  it('soma os níveis e o total de cada módulo', () => {
    const inv = parseInventario(
      JSON.stringify({
        niveis: { unitario: 5, componente: 2, integracao: 1, contrato: 1, e2e: 3, outro: 9 },
        modulos: [{ modulo: 'services/x', unitario: 5, integracao: 1 }, 'lixo'],
        e2e: [{ job: 'compose', passos: ['Conferir status', 3] }],
      }),
    );
    expect(inv).toEqual({
      total: 12,
      niveis: { unitario: 5, componente: 2, integracao: 1, contrato: 1, e2e: 3 },
      modulos: [
        {
          modulo: 'services/x',
          niveis: { unitario: 5, componente: 0, integracao: 1, contrato: 0 },
          total: 6,
        },
      ],
      e2e: [{ job: 'compose', passos: ['Conferir status'] }],
    });
  });

  it('sem níveis ou inválido não há inventário', () => {
    expect(parseInventario(undefined)).toBeUndefined();
    expect(parseInventario('{}')).toBeUndefined();
    expect(parseInventario('x')).toBeUndefined();
    expect(parseInventario('{"niveis":{}}')).toMatchObject({ total: 0, modulos: [], e2e: [] });
  });
});

describe('parseDefinitionOfDone', () => {
  it('agrupa itens por seção e marca os conferidos pelo CI', () => {
    const md = [
      '# Definition of Done',
      'Texto solto.',
      '- [ ] item antes de seção é ignorado',
      '## Funcionalidade',
      '- [ ] Teste unitário',
      '* [x] CI verde (CI)',
      '- item sem caixa não conta',
      '## Vazia',
      '## Release',
      '- [X] Rollback ensaiado',
    ].join('\n');
    expect(parseDefinitionOfDone(md)).toEqual([
      {
        titulo: 'Funcionalidade',
        itens: [
          { texto: 'Teste unitário', automatico: false },
          { texto: 'CI verde', automatico: true },
        ],
      },
      { titulo: 'Release', itens: [{ texto: 'Rollback ensaiado', automatico: false }] },
    ]);
    expect(parseDefinitionOfDone(undefined)).toEqual([]);
  });
});

describe('matrizDeRiscos', () => {
  it('agrupa por probabilidade-impacto', () => {
    const e = parseEstrategia(
      JSON.stringify({
        riscos: [risco(), risco({ id: 'R02' }), risco({ id: 'R03', probabilidade: 1 })],
      }),
    );
    const m = matrizDeRiscos(e.riscos);
    expect(m.get('2-3')!.map((r) => r.id)).toEqual(['R01', 'R02']);
    expect(m.get('1-3')!.map((r) => r.id)).toEqual(['R03']);
    expect(m.has('3-3')).toBe(false);
  });
});

describe('fontes reais de docs/qualidade', () => {
  it('a estratégia do repositório é lida sem problemas', () => {
    expect(ESTRATEGIA.problemas).toEqual([]);
    expect(ESTRATEGIA.riscos.length).toBeGreaterThanOrEqual(10);
    expect(ESTRATEGIA.criterios).toHaveLength(12);
    expect(ESTRATEGIA.cronograma.map((e) => e.dia)).toEqual([
      12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22,
    ]);
    // Toda lacuna diz em que dia será tratada.
    for (const r of ESTRATEGIA.riscos.filter((x) => x.lacuna)) expect(r.dia).toBeGreaterThan(11);
  });

  it('o inventário e a Definition of Done existem', () => {
    expect(INVENTARIO!.total).toBeGreaterThan(0);
    expect(INVENTARIO!.niveis.unitario).toBeGreaterThan(INVENTARIO!.niveis.e2e);
    expect(DEFINITION_OF_DONE.map((s) => s.titulo)).toEqual([
      'Funcionalidade',
      'Pull request',
      'Dia do plano',
      'Release',
    ]);
  });
});

describe('parseMedicoes', () => {
  it('lê cobertura e mutação com valores padrão', () => {
    const m = parseMedicoes(
      JSON.stringify({
        geradoEm: '2026-12-07T18:00:00Z',
        commit: 'abc',
        modulos: [
          { modulo: 'a', cobertura: { linhas: 95, ramos: 80 }, mutacao: { score: 40 } },
          { modulo: 'b', mutacao: { semScore: 1 }, cobertura: 'x' },
          { modulo: '' },
          'lixo',
          {
            modulo: 'c',
            mutacao: {
              score: 70,
              exemplos: [{ classe: 'C', linha: 'x', status: 'OUTRO' }, 3],
            },
          },
        ],
      }),
    );
    expect(m).toEqual({
      geradoEm: '2026-12-07T18:00:00Z',
      commit: 'abc',
      modulos: [
        {
          modulo: 'a',
          linhas: 95,
          ramos: 80,
          mutacao: {
            score: 40,
            forca: 40,
            total: 0,
            mortos: 0,
            sobreviventes: 0,
            semCobertura: 0,
            exemplos: [],
          },
        },
        { modulo: 'b', linhas: undefined, ramos: undefined, mutacao: undefined },
        expect.objectContaining({
          modulo: 'c',
          mutacao: expect.objectContaining({
            exemplos: [
              {
                classe: 'C',
                metodo: '',
                linha: 0,
                mutador: '',
                descricao: '',
                status: 'SURVIVED',
              },
            ],
          }),
        }),
      ],
    });
    expect(coberturaEnganosa(m!.modulos[0]!)).toBe(true);
    expect(coberturaEnganosa(m!.modulos[1]!)).toBe(false);
  });

  it('sem módulos não há medições', () => {
    expect(parseMedicoes(undefined)).toBeUndefined();
    expect(parseMedicoes('{}')).toBeUndefined();
    expect(parseMedicoes('{"modulos":[]}')).toEqual({
      geradoEm: undefined,
      commit: undefined,
      modulos: [],
    });
  });

  it('as medições do repositório existem e trazem a mutação dos serviços', () => {
    const pedidos = MEDICOES!.modulos.find((x) => x.modulo === 'services/pedidos-service');
    expect(pedidos!.mutacao!.score).toBeGreaterThanOrEqual(60);
  });
});
