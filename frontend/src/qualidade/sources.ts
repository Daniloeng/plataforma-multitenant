// Fontes lidas em build time pelo Vite (import.meta.glob eager + ?raw): a estratégia de testes de
// docs/qualidade. Nada é buscado em tempo de execução, então a página funciona no GitHub Pages.

import {
  parseDefinitionOfDone,
  parseEstrategia,
  parseInventario,
  type Estrategia,
  type Inventario,
  type SecaoDoD,
} from './estrategia';

const arquivos = import.meta.glob<string>(
  [
    '../../../docs/qualidade/estrategia.json',
    '../../../docs/qualidade/inventario-testes.json',
    '../../../docs/qualidade/definition-of-done.md',
  ],
  { query: '?raw', import: 'default', eager: true },
);

const ler = (nome: string): string | undefined =>
  Object.entries(arquivos).find(([caminho]) => caminho.endsWith(`/${nome}`))?.[1];

export const ESTRATEGIA: Estrategia = parseEstrategia(ler('estrategia.json'));
export const INVENTARIO: Inventario | undefined = parseInventario(ler('inventario-testes.json'));
export const DEFINITION_OF_DONE: SecaoDoD[] = parseDefinitionOfDone(ler('definition-of-done.md'));
