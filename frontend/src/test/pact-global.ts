// Antes dos testes de contrato: apaga os pacts do frontend, para que uma interação removida do
// teste também saia do arquivo (o Pact só acrescenta).
import { readdirSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

export default function setup(): void {
  const dir = fileURLToPath(new URL('../../../pacts', import.meta.url));
  let arquivos: string[] = [];
  try {
    arquivos = readdirSync(dir);
  } catch {
    return;
  }
  for (const arquivo of arquivos) {
    if (arquivo.startsWith('frontend-') && arquivo.endsWith('.json')) rmSync(join(dir, arquivo));
  }
}
