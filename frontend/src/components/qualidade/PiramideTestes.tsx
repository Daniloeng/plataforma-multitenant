import { NIVEIS, NOME_NIVEL, type Inventario, type Nivel } from '../../qualidade/estrategia';

const formato = new Intl.NumberFormat('pt-BR');

// Ordem visual da pirâmide: ponta (E2E) em cima, base (unitário) embaixo.
const DE_CIMA_PARA_BAIXO: Nivel[] = [...NIVEIS].reverse().filter((n) => n !== 'contrato');
const COLUNAS = ['unitario', 'componente', 'integracao', 'contrato'] as const;

/** Pirâmide invertida: mais testes de integração do que unitários no módulo. */
export function piramideInvertida(m: Inventario['modulos'][number]): boolean {
  return m.niveis.integracao > m.niveis.unitario;
}

export function PiramideTestes({ inventario }: { inventario?: Inventario | null }) {
  if (!inventario) {
    return (
      <section className="section" aria-labelledby="piramide-title">
        <h2 id="piramide-title">Pirâmide de testes</h2>
        <p className="muted">Inventário de testes não encontrado.</p>
      </section>
    );
  }
  const maior = Math.max(1, ...DE_CIMA_PARA_BAIXO.map((n) => inventario.niveis[n]));
  const invertidos = inventario.modulos.filter(piramideInvertida);

  return (
    <section className="section" aria-labelledby="piramide-title">
      <h2 id="piramide-title">Pirâmide de testes</h2>
      <p className="section__intro muted">
        {formato.format(inventario.total)} testes automatizados, classificados pelo que usam
        (Testcontainers, Spring, tela) e não pelo nome do arquivo. Os{' '}
        {formato.format(inventario.niveis.contrato)} testes de contrato ficam ao lado da pirâmide:
        protegem a fronteira entre serviços.
      </p>
      <div className="card piramide">
        <ol className="piramide__niveis" aria-label="Testes por nível">
          {DE_CIMA_PARA_BAIXO.map((n) => {
            const qtd = inventario.niveis[n];
            return (
              <li key={n} className="piramide__nivel" aria-label={`${NOME_NIVEL[n]}: ${qtd}`}>
                <span
                  className={`piramide__barra piramide__barra--${n}`}
                  style={{ width: `${Math.max(12, Math.round((qtd / maior) * 100))}%` }}
                >
                  <span className="num">{formato.format(qtd)}</span>
                </span>
                <span className="piramide__rotulo">{NOME_NIVEL[n]}</span>
              </li>
            );
          })}
        </ol>
        <p className="piramide__contrato">
          <span className="pill pill--publica">Contrato</span>{' '}
          <span className="num">{formato.format(inventario.niveis.contrato)}</span> testes
        </p>
      </div>

      {invertidos.length > 0 ? (
        <div className="alert alert--warn" role="note">
          <strong>Pirâmide invertida:</strong> {invertidos.map((m) => m.modulo).join(', ')}{' '}
          {invertidos.length === 1 ? 'tem' : 'têm'} mais testes de integração do que unitários.
        </div>
      ) : null}

      <div className="table-scroll card" role="region" aria-label="Testes por módulo" tabIndex={0}>
        <table className="matrix">
          <caption className="sr-only">Quantidade de testes por módulo e por nível</caption>
          <thead>
            <tr>
              <th scope="col">Módulo</th>
              {COLUNAS.map((c) => (
                <th key={c} scope="col">
                  {NOME_NIVEL[c]}
                </th>
              ))}
              <th scope="col">Total</th>
            </tr>
          </thead>
          <tbody>
            {inventario.modulos.map((m) => (
              <tr key={m.modulo} data-invertida={piramideInvertida(m) || undefined}>
                <th scope="row">
                  <code>{m.modulo}</code>
                </th>
                {COLUNAS.map((c) => (
                  <td key={c} className="num">
                    {m.niveis[c] || <span className="muted">—</span>}
                  </td>
                ))}
                <td className="num">
                  <strong>{m.total}</strong>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {inventario.e2e.length > 0 ? (
        <details className="card piramide__e2e">
          <summary>Cenários de ponta a ponta no CI ({inventario.niveis.e2e})</summary>
          {inventario.e2e.map((j) => (
            <div key={j.job}>
              <h3>
                Job <code>{j.job}</code>
              </h3>
              <ul>
                {j.passos.map((p, n) => (
                  <li key={`${n}-${p}`}>{p}</li>
                ))}
              </ul>
            </div>
          ))}
        </details>
      ) : null}
    </section>
  );
}
