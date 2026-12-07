import type { Criterio, EtapaCronograma, SecaoDoD, Situacao } from '../../qualidade/estrategia';

const NOME_SITUACAO: Record<Situacao, string> = {
  atendido: 'Atendido',
  parcial: 'Parcial',
  pendente: 'Pendente',
};

const CLASSE_SITUACAO: Record<Situacao, string> = {
  atendido: 'pill--up',
  parcial: 'pill--pendente',
  pendente: 'pill--planned',
};

export function CriteriosGoNoGo({ criterios }: { criterios: readonly Criterio[] }) {
  const bloqueantes = criterios.filter((c) => c.bloqueante);
  const atendidos = bloqueantes.filter((c) => c.situacao === 'atendido').length;
  return (
    <section className="section" aria-labelledby="criterios-title">
      <h2 id="criterios-title">Critérios go/no-go</h2>
      <p className="section__intro muted">
        Um critério bloqueante não atendido é NO-GO; um não bloqueante pode virar GO condicional.
        Bloqueantes atendidos hoje: {atendidos} de {bloqueantes.length}.
      </p>
      {criterios.length === 0 ? (
        <p className="muted">Nenhum critério registrado.</p>
      ) : (
        <div className="table-scroll card" role="region" aria-label="Critérios" tabIndex={0}>
          <table className="tabela-qualidade">
            <caption className="sr-only">Critérios go/no-go da versão 1.0.0</caption>
            <thead>
              <tr>
                <th scope="col">Critério</th>
                <th scope="col">Limite para GO</th>
                <th scope="col">Bloqueante</th>
                <th scope="col">Evidência</th>
                <th scope="col">Dia</th>
                <th scope="col">Situação</th>
              </tr>
            </thead>
            <tbody>
              {criterios.map((c) => (
                <tr key={c.id}>
                  <th scope="row">{c.criterio}</th>
                  <td>{c.limite}</td>
                  <td>{c.bloqueante ? 'Sim' : 'Não'}</td>
                  <td>{c.evidencia}</td>
                  <td className="num">{c.dia || '—'}</td>
                  <td>
                    <span className={`pill ${CLASSE_SITUACAO[c.situacao]}`}>
                      {NOME_SITUACAO[c.situacao]}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

export function DefinitionOfDone({ secoes }: { secoes: readonly SecaoDoD[] }) {
  return (
    <section className="section" aria-labelledby="dod-title">
      <h2 id="dod-title">Definition of Done</h2>
      {secoes.length === 0 ? (
        <p className="muted">Definition of Done não encontrada.</p>
      ) : (
        <div className="dod">
          {secoes.map((s, n) => (
            <div key={`${n}-${s.titulo}`} className="card dod__secao">
              <h3>{s.titulo}</h3>
              <ul className="dod__itens" aria-label={s.titulo}>
                {s.itens.map((i, n) => (
                  <li key={`${n}-${i.texto}`}>
                    <span aria-hidden="true">☐</span> <span>{i.texto}</span>
                    {i.automatico ? (
                      <span className="pill pill--publica" title="Conferido pelo CI">
                        CI
                      </span>
                    ) : null}
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      )}
    </section>
  );
}

export function CronogramaQa({
  etapas,
  diaAtual,
}: {
  etapas: readonly EtapaCronograma[];
  diaAtual: number;
}) {
  if (etapas.length === 0) return null;
  return (
    <section className="section" aria-labelledby="cronograma-title">
      <h2 id="cronograma-title">Plano de testes (Dias 12 a 22)</h2>
      <ol className="card cronograma" aria-label="Cronograma de QA">
        {etapas.map((e, n) => {
          const estado = e.dia < diaAtual ? 'feito' : e.dia === diaAtual ? 'atual' : 'futuro';
          return (
            <li
              key={`${n}-${e.dia}`}
              className={`cronograma__dia cronograma__dia--${estado}`}
              aria-current={estado === 'atual' ? 'step' : undefined}
            >
              <span className="num cronograma__numero">Dia {e.dia}</span>
              <span>
                <strong>{e.tema}</strong>
                <span className="muted"> · {e.entrega}</span>
              </span>
              {estado === 'feito' ? <span className="pill pill--up">Feito</span> : null}
              {estado === 'atual' ? <span className="pill pill--pendente">Hoje</span> : null}
            </li>
          );
        })}
      </ol>
    </section>
  );
}
