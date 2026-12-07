import { REPOSITORY_URL } from '../../data/roadmap';
import { totaisDeEventos, type CoberturaEvento, type PactResumo } from '../../qualidade/contratos';

interface Props {
  pacts: readonly PactResumo[];
  eventos: readonly CoberturaEvento[];
}

const TIPO: Record<PactResumo['tipo'], string> = { http: 'API HTTP', mensagem: 'Eventos Pulsar' };

/** Situação dos contratos: pacts versionados e eventos com ou sem pact de cada consumidor. */
export function ContratosStatus({ pacts, eventos }: Props) {
  const { cobertos, declarados } = totaisDeEventos(eventos);
  const interacoes = pacts.reduce((soma, p) => soma + p.interacoes.length, 0);
  const lacunas = eventos.flatMap((e) =>
    e.consumidores.filter((c) => !c.comPact).map((c) => `${e.evento} → ${c.nome}`),
  );

  return (
    <section className="section" aria-labelledby="contratos-title">
      <h2 id="contratos-title">Contratos entre serviços</h2>
      <p className="muted">
        Cada consumidor grava num pact só o que usa; o provedor repete as interações no{' '}
        <code>mvn verify</code>. O CI falha se um provedor deixar de cumprir um pact ou se o pact
        versionado em{' '}
        <a href={`${REPOSITORY_URL}/tree/main/pacts`} target="_blank" rel="noreferrer">
          pacts/
        </a>{' '}
        não for o que os testes geram.
      </p>
      {pacts.length === 0 ? (
        <p className="muted">Nenhum pact versionado ainda.</p>
      ) : (
        <>
          <p>
            <strong className="num">{pacts.length}</strong> pacts com{' '}
            <strong className="num">{interacoes}</strong> interações; eventos com pact de mensagem:{' '}
            <strong className="num">
              {cobertos} de {declarados}
            </strong>{' '}
            pares evento → consumidor.
          </p>
          <div className="table-scroll card" role="region" aria-label="Pacts" tabIndex={0}>
            <table>
              <thead>
                <tr>
                  <th scope="col">Consumidor</th>
                  <th scope="col">Provedor</th>
                  <th scope="col">Tipo</th>
                  <th scope="col">Interações</th>
                </tr>
              </thead>
              <tbody>
                {pacts.map((p) => (
                  <tr key={p.arquivo}>
                    <td>{p.consumidor}</td>
                    <td>{p.provedor}</td>
                    <td>{TIPO[p.tipo]}</td>
                    <td>
                      <details>
                        <summary>
                          <span className="num">{p.interacoes.length}</span>
                        </summary>
                        <ul>
                          {p.interacoes.map((i) => (
                            <li key={i.descricao}>
                              {i.descricao}
                              {i.estados.length > 0 ? (
                                <span className="muted"> (dado que {i.estados.join('; ')})</span>
                              ) : null}
                            </li>
                          ))}
                        </ul>
                      </details>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}

      <h3>Eventos e consumidores</h3>
      <div
        className="table-scroll card"
        role="region"
        aria-label="Eventos e consumidores"
        tabIndex={0}
      >
        <table>
          <thead>
            <tr>
              <th scope="col">Evento</th>
              <th scope="col">Produtor</th>
              <th scope="col">Consumidores declarados</th>
            </tr>
          </thead>
          <tbody>
            {eventos.map((e) => (
              <tr key={e.evento}>
                <td>
                  <code>{e.evento}</code>
                </td>
                <td>{e.produtor}</td>
                <td>
                  {e.consumidores.length === 0 ? (
                    <span className="muted">nenhum</span>
                  ) : (
                    e.consumidores.map((c) => (
                      <span
                        key={c.nome}
                        className={`pill ${c.comPact ? 'pill--up' : 'pill--planned'}`}
                        title={c.comPact ? 'Pact de mensagem verificado no CI' : 'Sem pact ainda'}
                      >
                        {c.nome}: {c.comPact ? 'com pact' : 'sem pact'}
                      </span>
                    ))
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {lacunas.length > 0 ? (
        <p className="muted">
          Sem pact ainda: {lacunas.join(', ')}. O formato desses eventos continua protegido pela
          compatibilidade de schema abaixo.
        </p>
      ) : null}

      <h3>Compatibilidade dos schemas</h3>
      <ul>
        <li>
          No repositório, cada <code>.avsc</code> evolui de forma compatível com a linha de base
          publicada (<code>BaselineCompatibilityTest</code>, regra FULL do ADR-0004).
        </li>
        <li>
          No broker, o CI do Compose pergunta ao registry do Pulsar se o schema atual de cada evento
          pode ser registrado no tópico (<code>scripts/contratos/registry.py</code>).
        </li>
        <li>
          No navegador, os mocks do modo demo repetem as interações dos pacts do frontend, para a
          demonstração não se afastar da API real.
        </li>
      </ul>
    </section>
  );
}
