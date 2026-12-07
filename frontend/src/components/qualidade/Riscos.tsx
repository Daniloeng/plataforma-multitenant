import { useState } from 'react';
import {
  NOME_NIVEL,
  matrizDeRiscos,
  type Prioridade,
  type Risco,
} from '../../qualidade/estrategia';

export const NOME_PRIORIDADE: Record<Prioridade, string> = {
  alta: 'Alta',
  media: 'Média',
  baixa: 'Baixa',
};

const PROBABILIDADE = ['Rara', 'Possível', 'Provável'];
const IMPACTO = ['Incômodo', 'Sério', 'Crítico'];

/** Matriz probabilidade × impacto: impacto nas linhas (crítico em cima). */
export function MatrizRiscos({ riscos }: { riscos: readonly Risco[] }) {
  const matriz = matrizDeRiscos(riscos);
  return (
    <div className="table-scroll card" role="region" aria-label="Matriz de riscos" tabIndex={0}>
      <table className="matriz-riscos">
        <caption className="sr-only">Riscos por impacto (linhas) e probabilidade (colunas)</caption>
        <thead>
          <tr>
            <th scope="col">Impacto \ Probabilidade</th>
            {PROBABILIDADE.map((p, i) => (
              <th key={p} scope="col">
                {i + 1} {p}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {[3, 2, 1].map((impacto) => (
            <tr key={impacto}>
              <th scope="row">
                {impacto} {IMPACTO[impacto - 1]}
              </th>
              {[1, 2, 3].map((prob) => {
                const doCelula = matriz.get(`${prob}-${impacto}`) ?? [];
                const pontos = prob * impacto;
                const prioridade = pontos >= 6 ? 'alta' : pontos >= 3 ? 'media' : 'baixa';
                return (
                  <td
                    key={prob}
                    className={`matriz-riscos__celula matriz-riscos__celula--${prioridade}`}
                    aria-label={`Probabilidade ${prob}, impacto ${impacto}: ${
                      doCelula.map((r) => r.id).join(', ') || 'nenhum risco'
                    }`}
                  >
                    {doCelula.map((r) => (
                      <span key={r.id} className="matriz-riscos__id" title={r.titulo}>
                        {r.id}
                      </span>
                    ))}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

type Filtro = 'todos' | 'alta' | 'lacuna';

const FILTROS: { valor: Filtro; rotulo: string }[] = [
  { valor: 'todos', rotulo: 'Todos' },
  { valor: 'alta', rotulo: 'Prioridade alta' },
  { valor: 'lacuna', rotulo: 'Com lacuna' },
];

export function filtrarRiscos(riscos: readonly Risco[], filtro: Filtro): Risco[] {
  if (filtro === 'alta') return riscos.filter((r) => r.prioridade === 'alta');
  if (filtro === 'lacuna') return riscos.filter((r) => r.lacuna);
  return [...riscos];
}

function CartaoRisco({ risco }: { risco: Risco }) {
  return (
    <li id={`risco-${risco.id}`} className="card risco" aria-label={`${risco.id}: ${risco.titulo}`}>
      <div className="risco__head">
        <h3>
          <span className="num muted">{risco.id}</span> {risco.titulo}
        </h3>
        <span className={`pill pill--prioridade-${risco.prioridade}`}>
          {NOME_PRIORIDADE[risco.prioridade]} · {risco.probabilidade} × {risco.impacto}
        </span>
      </div>
      <p className="muted risco__area">{risco.area}</p>
      <dl className="risco__campos">
        <dt>Causa</dt>
        <dd>{risco.causa}</dd>
        <dt>Mitigação</dt>
        <dd>{risco.mitigacao}</dd>
        {risco.niveis.length > 0 ? (
          <>
            <dt>Níveis</dt>
            <dd>{risco.niveis.map((n) => NOME_NIVEL[n]).join(' · ')}</dd>
          </>
        ) : null}
      </dl>
      {risco.testes.length > 0 ? (
        <details className="risco__testes">
          <summary>
            {risco.testes.length} {risco.testes.length === 1 ? 'teste' : 'testes'} que mitigam
          </summary>
          <ul>
            {risco.testes.map((t) => (
              <li key={t.ref}>
                <a href={t.url} target="_blank" rel="noreferrer">
                  <code>{t.rotulo}</code>
                </a>
              </li>
            ))}
          </ul>
        </details>
      ) : (
        <p className="risco__sem-teste">Nenhum teste mitiga este risco ainda.</p>
      )}
      {risco.lacuna ? (
        <p className="risco__lacuna">
          <strong>Lacuna{risco.dia ? ` (Dia ${risco.dia})` : ''}:</strong> {risco.lacuna}
        </p>
      ) : null}
    </li>
  );
}

export function Riscos({ riscos }: { riscos: readonly Risco[] }) {
  const [filtro, setFiltro] = useState<Filtro>('todos');
  const visiveis = filtrarRiscos(riscos, filtro);
  return (
    <section className="section" aria-labelledby="riscos-title">
      <h2 id="riscos-title">Análise de riscos</h2>
      <p className="section__intro muted">
        Prioridade = probabilidade × impacto (6 a 9 alta, 3 a 4 média, 1 a 2 baixa). Cada risco
        aponta os testes que o mitigam; o CI falha se um deles deixar de existir.
      </p>
      {riscos.length === 0 ? (
        <p className="muted">Nenhum risco registrado.</p>
      ) : (
        <>
          <MatrizRiscos riscos={riscos} />
          <div className="filters riscos__filtros" role="group" aria-label="Filtrar riscos">
            {FILTROS.map((f) => (
              <button
                key={f.valor}
                type="button"
                className="chip"
                aria-pressed={filtro === f.valor}
                onClick={() => setFiltro(f.valor)}
              >
                {f.rotulo}
              </button>
            ))}
          </div>
          <ul className="riscos" aria-label="Riscos">
            {visiveis.map((r) => (
              <CartaoRisco key={r.id} risco={r} />
            ))}
          </ul>
        </>
      )}
    </section>
  );
}
