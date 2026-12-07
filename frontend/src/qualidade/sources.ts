// Fontes lidas em build time pelo Vite (import.meta.glob eager + ?raw): a estratégia de testes de
// docs/qualidade. Nada é buscado em tempo de execução, então a página funciona no GitHub Pages.

import {
  parseDefinitionOfDone,
  parseEstrategia,
  parseInventario,
  parseMedicoes,
  type Estrategia,
  type Inventario,
  type Medicoes,
  type SecaoDoD,
} from './estrategia';
import { parsePacts, type PactResumo } from './contratos';

const arquivos = import.meta.glob<string>(
  [
    '../../../docs/qualidade/estrategia.json',
    '../../../docs/qualidade/inventario-testes.json',
    '../../../docs/qualidade/definition-of-done.md',
    '../../../docs/qualidade/medicoes.json',
  ],
  { query: '?raw', import: 'default', eager: true },
);

const ler = (nome: string): string | undefined =>
  Object.entries(arquivos).find(([caminho]) => caminho.endsWith(`/${nome}`))?.[1];

export const ESTRATEGIA: Estrategia = parseEstrategia(ler('estrategia.json'));
export const INVENTARIO: Inventario | undefined = parseInventario(ler('inventario-testes.json'));
export const MEDICOES: Medicoes | undefined = parseMedicoes(ler('medicoes.json'));
export const DEFINITION_OF_DONE: SecaoDoD[] = parseDefinitionOfDone(ler('definition-of-done.md'));

// Pacts versionados na raiz (Dia 14): o frontend e os serviços como consumidores.
const pacts = import.meta.glob<string>('../../../pacts/*.json', {
  query: '?raw',
  import: 'default',
  eager: true,
});

export const PACTS: PactResumo[] = parsePacts(pacts);
