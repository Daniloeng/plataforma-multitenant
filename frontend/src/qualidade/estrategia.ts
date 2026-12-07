// Leitura da estratégia de testes (docs/qualidade): riscos, critérios go/no-go, cronograma,
// inventário de testes e Definition of Done. Funções puras; as fontes vêm de sources.ts.

import { REPOSITORY_URL } from '../data/roadmap';

export const NIVEIS = ['unitario', 'componente', 'integracao', 'contrato', 'e2e'] as const;
export type Nivel = (typeof NIVEIS)[number];

export const NOME_NIVEL: Record<Nivel, string> = {
  unitario: 'Unitário',
  componente: 'Componente',
  integracao: 'Integração',
  contrato: 'Contrato',
  e2e: 'Ponta a ponta',
};

export type Prioridade = 'alta' | 'media' | 'baixa';

export interface TesteRastreado {
  /** Texto original: caminho#método. */
  ref: string;
  /** Nome curto para exibir: Classe.método ou o passo do CI. */
  rotulo: string;
  url: string;
}

export interface Risco {
  id: string;
  titulo: string;
  area: string;
  causa: string;
  probabilidade: number;
  impacto: number;
  pontos: number;
  prioridade: Prioridade;
  mitigacao: string;
  niveis: Nivel[];
  testes: TesteRastreado[];
  lacuna?: string;
  dia?: number;
}

export type Situacao = 'atendido' | 'parcial' | 'pendente';

export interface Criterio {
  id: string;
  criterio: string;
  limite: string;
  bloqueante: boolean;
  evidencia: string;
  dia: number;
  situacao: Situacao;
  riscos: string[];
}

export interface EtapaCronograma {
  dia: number;
  tema: string;
  entrega: string;
}

export interface Estrategia {
  versao: string;
  atualizadaEm: string;
  riscos: Risco[];
  criterios: Criterio[];
  cronograma: EtapaCronograma[];
  problemas: string[];
}

export interface ModuloInventario {
  modulo: string;
  niveis: Record<Exclude<Nivel, 'e2e'>, number>;
  total: number;
}

export interface Inventario {
  total: number;
  niveis: Record<Nivel, number>;
  modulos: ModuloInventario[];
  e2e: { job: string; passos: string[] }[];
}

export interface SecaoDoD {
  titulo: string;
  itens: { texto: string; automatico: boolean }[];
}

/** 6 a 9 alta, 3 a 4 média, 1 a 2 baixa (a escala de estrategia.json). */
export function prioridadeDe(pontos: number): Prioridade {
  if (pontos >= 6) return 'alta';
  if (pontos >= 3) return 'media';
  return 'baixa';
}

/** URL do teste no GitHub; para o CI, o arquivo do workflow. */
export function testeRastreado(ref: string): TesteRastreado {
  // Só o primeiro # separa: o nome de um passo do CI pode ter outro.
  const corte = ref.indexOf('#');
  const caminho = corte < 0 ? ref : ref.slice(0, corte);
  const metodo = corte < 0 ? undefined : ref.slice(corte + 1);
  const classe = caminho
    .slice(caminho.lastIndexOf('/') + 1)
    .replace(/\.(java|tsx?|ya?ml)$/, '')
    .replace(/\.test$/, '');
  let rotulo = metodo ? `${classe}.${metodo}` : classe;
  if (caminho.startsWith('.github/workflows/')) rotulo = `CI: ${metodo ?? classe}`;
  return { ref, rotulo, url: `${REPOSITORY_URL}/blob/main/${caminho}` };
}

const isRecord = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v);
const texto = (v: unknown): string => (typeof v === 'string' ? v : '');
const numero = (v: unknown): number | undefined =>
  typeof v === 'number' && Number.isFinite(v) ? v : undefined;
const textos = (v: unknown): string[] =>
  Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : [];
const nota = (v: unknown): number | undefined => {
  const n = numero(v);
  return n !== undefined && [1, 2, 3].includes(n) ? n : undefined;
};

function lerRisco(v: unknown, problemas: string[]): Risco | undefined {
  if (!isRecord(v) || !texto(v.id) || !texto(v.titulo)) {
    problemas.push('Risco sem id ou título ignorado.');
    return undefined;
  }
  const probabilidade = nota(v.probabilidade);
  const impacto = nota(v.impacto);
  if (probabilidade === undefined || impacto === undefined) {
    problemas.push(`${texto(v.id)}: probabilidade e impacto devem ser 1, 2 ou 3.`);
    return undefined;
  }
  const pontos = probabilidade * impacto;
  return {
    id: texto(v.id),
    titulo: texto(v.titulo),
    area: texto(v.area),
    causa: texto(v.causa),
    probabilidade,
    impacto,
    pontos,
    prioridade: prioridadeDe(pontos),
    mitigacao: texto(v.mitigacao),
    niveis: textos(v.niveis).filter((n): n is Nivel => (NIVEIS as readonly string[]).includes(n)),
    testes: textos(v.testes).map(testeRastreado),
    lacuna: texto(v.lacuna) || undefined,
    dia: numero(v.dia),
  };
}

function lerCriterio(v: unknown): Criterio | undefined {
  if (!isRecord(v) || !texto(v.id) || !texto(v.criterio)) return undefined;
  const situacao = texto(v.situacao);
  return {
    id: texto(v.id),
    criterio: texto(v.criterio),
    limite: texto(v.limite),
    bloqueante: v.bloqueante === true,
    evidencia: texto(v.evidencia),
    dia: numero(v.dia) ?? 0,
    situacao: situacao === 'atendido' || situacao === 'parcial' ? situacao : 'pendente',
    riscos: textos(v.riscos),
  };
}

function lerJson(raw: string | undefined, nome: string, problemas: string[]): unknown {
  if (raw === undefined) {
    problemas.push(`${nome} não encontrado.`);
    return undefined;
  }
  try {
    return JSON.parse(raw);
  } catch {
    problemas.push(`${nome}: JSON inválido.`);
    return undefined;
  }
}

/** Lê estrategia.json; riscos ordenados por pontos (maior primeiro) e depois por id. */
export function parseEstrategia(raw: string | undefined): Estrategia {
  const problemas: string[] = [];
  const json = lerJson(raw, 'estrategia.json', problemas);
  const obj = isRecord(json) ? json : {};
  const riscos = (Array.isArray(obj.riscos) ? obj.riscos : [])
    .map((r) => lerRisco(r, problemas))
    .filter((r): r is Risco => r !== undefined)
    .sort((a, b) => b.pontos - a.pontos || a.id.localeCompare(b.id));
  const criterios = (Array.isArray(obj.criterios) ? obj.criterios : [])
    .map(lerCriterio)
    .filter((c): c is Criterio => c !== undefined);
  const cronograma = (Array.isArray(obj.cronograma) ? obj.cronograma : [])
    .filter(isRecord)
    .map((e) => ({ dia: numero(e.dia) ?? 0, tema: texto(e.tema), entrega: texto(e.entrega) }))
    .filter((e) => e.dia > 0);
  return {
    versao: texto(obj.versao) || '—',
    atualizadaEm: texto(obj.atualizadaEm) || '—',
    riscos,
    criterios,
    cronograma,
    problemas,
  };
}

/** Lê inventario-testes.json (gerado por scripts/qualidade/qualidade.py). */
export function parseInventario(raw: string | undefined): Inventario | undefined {
  const json = lerJson(raw, 'inventario-testes.json', []);
  if (!isRecord(json) || !isRecord(json.niveis)) return undefined;
  const brutos = json.niveis;
  const niveis = Object.fromEntries(NIVEIS.map((n) => [n, numero(brutos[n]) ?? 0])) as Record<
    Nivel,
    number
  >;
  const modulos = (Array.isArray(json.modulos) ? json.modulos : []).filter(isRecord).map((m) => {
    const porNivel = {
      unitario: numero(m.unitario) ?? 0,
      componente: numero(m.componente) ?? 0,
      integracao: numero(m.integracao) ?? 0,
      contrato: numero(m.contrato) ?? 0,
    };
    return {
      modulo: texto(m.modulo),
      niveis: porNivel,
      total: Object.values(porNivel).reduce((a, b) => a + b, 0),
    };
  });
  const e2e = (Array.isArray(json.e2e) ? json.e2e : [])
    .filter(isRecord)
    .map((j) => ({ job: texto(j.job), passos: textos(j.passos) }));
  return {
    total: Object.values(niveis).reduce((a, b) => a + b, 0),
    niveis,
    modulos,
    e2e,
  };
}

/**
 * Lê a Definition of Done: seções "## Título" com itens "- [ ] texto". "(CI)" no item marca a
 * conferência automática e sai do texto.
 */
export function parseDefinitionOfDone(markdown: string | undefined): SecaoDoD[] {
  const secoes: SecaoDoD[] = [];
  for (const linha of (markdown ?? '').split(/\r?\n/)) {
    const h = /^##\s+(.+?)\s*$/.exec(linha);
    if (h) {
      secoes.push({ titulo: h[1]!, itens: [] });
      continue;
    }
    const item = /^\s*[-*]\s+\[[ xX]\]\s+(.+?)\s*$/.exec(linha);
    const atual = secoes[secoes.length - 1];
    if (item && atual) {
      const automatico = /\(CI\)/.test(item[1]!);
      atual.itens.push({ texto: item[1]!.replace(/\s*\(CI\)\s*/g, ' ').trim(), automatico });
    }
  }
  return secoes.filter((s) => s.itens.length > 0);
}

/** Riscos agrupados na matriz 3 × 3: chave "probabilidade-impacto". */
export function matrizDeRiscos(riscos: readonly Risco[]): Map<string, Risco[]> {
  const matriz = new Map<string, Risco[]>();
  for (const r of riscos) {
    const chave = `${r.probabilidade}-${r.impacto}`;
    matriz.set(chave, [...(matriz.get(chave) ?? []), r]);
  }
  return matriz;
}

// --- Medições de cobertura e mutação (Dia 13): docs/qualidade/medicoes.json ---

export interface Sobrevivente {
  classe: string;
  metodo: string;
  linha: number;
  mutador: string;
  descricao: string;
  status: 'SURVIVED' | 'NO_COVERAGE';
}

export interface Mutacao {
  /** Mutantes detectados / total, em %. */
  score: number;
  /** Detectados / mutantes em código coberto, em %: o quanto os testes conferem o que executam. */
  forca: number;
  total: number;
  mortos: number;
  sobreviventes: number;
  semCobertura: number;
  exemplos: Sobrevivente[];
}

export interface MedicaoModulo {
  modulo: string;
  linhas?: number;
  ramos?: number;
  mutacao?: Mutacao;
}

export interface Medicoes {
  geradoEm?: string;
  commit?: string;
  modulos: MedicaoModulo[];
}

/** Mutation score mínimo (critério C10) e distância que denuncia cobertura enganosa. */
export const MUTACAO_MINIMA = 60;
export const DISTANCIA_ENGANOSA = 30;

function lerMutacao(v: unknown): Mutacao | undefined {
  if (!isRecord(v)) return undefined;
  const score = numero(v.score);
  if (score === undefined) return undefined;
  const exemplos = (Array.isArray(v.exemplos) ? v.exemplos : []).filter(isRecord).map((e) => ({
    classe: texto(e.classe),
    metodo: texto(e.metodo),
    linha: numero(e.linha) ?? 0,
    mutador: texto(e.mutador),
    descricao: texto(e.descricao),
    status: (e.status === 'NO_COVERAGE' ? 'NO_COVERAGE' : 'SURVIVED') as Sobrevivente['status'],
  }));
  return {
    score,
    forca: numero(v.forca) ?? score,
    total: numero(v.total) ?? 0,
    mortos: numero(v.mortos) ?? 0,
    sobreviventes: numero(v.sobreviventes) ?? 0,
    semCobertura: numero(v.semCobertura) ?? 0,
    exemplos,
  };
}

/** Lê medicoes.json (gerado por scripts/qualidade/medicoes.py no CI). */
export function parseMedicoes(raw: string | undefined): Medicoes | undefined {
  const json = lerJson(raw, 'medicoes.json', []);
  if (!isRecord(json) || !Array.isArray(json.modulos)) return undefined;
  const modulos = json.modulos
    .filter(isRecord)
    .filter((m) => texto(m.modulo))
    .map((m) => {
      const cobertura = isRecord(m.cobertura) ? m.cobertura : {};
      return {
        modulo: texto(m.modulo),
        linhas: numero(cobertura.linhas),
        ramos: numero(cobertura.ramos),
        mutacao: lerMutacao(m.mutacao),
      };
    });
  return {
    geradoEm: texto(json.geradoEm) || undefined,
    commit: texto(json.commit) || undefined,
    modulos,
  };
}

/** Cobertura alta com mutação baixa: os testes passam pelas linhas sem conferir o resultado. */
export function coberturaEnganosa(m: MedicaoModulo): boolean {
  return (
    m.linhas !== undefined &&
    m.mutacao !== undefined &&
    m.linhas - m.mutacao.score >= DISTANCIA_ENGANOSA
  );
}
