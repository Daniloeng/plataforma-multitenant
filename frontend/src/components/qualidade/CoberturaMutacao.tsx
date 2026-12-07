import { REPOSITORY_URL } from '../../data/roadmap';
import {
  MUTACAO_MINIMA,
  coberturaEnganosa,
  type MedicaoModulo,
  type Medicoes,
} from '../../qualidade/estrategia';

const pct = (v: number | undefined) =>
  v === undefined ? '—' : `${v.toLocaleString('pt-BR', { maximumFractionDigits: 1 })}%`;

const MUTADORES: Record<string, string> = {
  ConditionalsBoundaryMutator: 'limite de comparação (< vira <=)',
  NegateConditionalsMutator: 'condição invertida',
  RemoveConditionalMutator_EQUAL_ELSE: 'if sempre falso',
  RemoveConditionalMutator_EQUAL_IF: 'if sempre verdadeiro',
  VoidMethodCallMutator: 'chamada removida',
  MathMutator: 'operação trocada (+ vira -)',
  IncrementsMutator: 'incremento trocado',
  PrimitiveReturnsMutator: 'retorno vira 0',
  EmptyObjectReturnValsMutator: 'retorno vazio',
  NullReturnValsMutator: 'retorno null',
  BooleanTrueReturnValsMutator: 'retorno sempre true',
  BooleanFalseReturnValsMutator: 'retorno sempre false',
};

function Barra({ valor, alerta }: { valor: number | undefined; alerta?: boolean }) {
  if (valor === undefined) return <span className="muted">—</span>;
  return (
    <span className="medida">
      <span className="medida__trilho" aria-hidden="true">
        <span
          className={`medida__barra${alerta ? ' medida__barra--alerta' : ''}`}
          style={{ width: `${Math.min(100, Math.max(0, valor))}%` }}
        />
      </span>
      <span className="num">{pct(valor)}</span>
    </span>
  );
}

function Sobreviventes({ m }: { m: MedicaoModulo }) {
  const exemplos = m.mutacao?.exemplos ?? [];
  if (exemplos.length === 0) return null;
  return (
    <details className="card sobreviventes">
      <summary>
        <code>{m.modulo}</code>: {m.mutacao!.sobreviventes} sobreviventes e{' '}
        {m.mutacao!.semCobertura} sem cobertura (até {exemplos.length} exemplos)
      </summary>
      <ul>
        {exemplos.map((e, i) => {
          const classe = e.classe.slice(e.classe.lastIndexOf('.') + 1);
          return (
            <li key={`${i}-${e.classe}-${e.linha}`}>
              <code>
                {classe}.{e.metodo}:{e.linha}
              </code>{' '}
              <span
                className={`pill ${e.status === 'SURVIVED' ? 'pill--pendente' : 'pill--planned'}`}
              >
                {e.status === 'SURVIVED' ? 'sobreviveu' : 'sem cobertura'}
              </span>{' '}
              <span className="muted">{MUTADORES[e.mutador] ?? e.descricao}</span>
            </li>
          );
        })}
      </ul>
    </details>
  );
}

export function CoberturaMutacao({ medicoes }: { medicoes?: Medicoes | null }) {
  return (
    <section className="section" aria-labelledby="cobertura-title">
      <h2 id="cobertura-title">Cobertura e mutação</h2>
      {!medicoes || medicoes.modulos.length === 0 ? (
        <p className="muted">Medições ainda não geradas (saem do CI a cada push na main).</p>
      ) : (
        <PainelMedicoes medicoes={medicoes} />
      )}
    </section>
  );
}

function PainelMedicoes({ medicoes }: { medicoes: Medicoes }) {
  const comMutacao = medicoes.modulos.filter((m) => m.mutacao);
  const abaixo = comMutacao.filter((m) => m.mutacao!.score < MUTACAO_MINIMA);
  const enganosos = medicoes.modulos.filter(coberturaEnganosa);
  return (
    <>
      <p className="section__intro muted">
        Cobertura diz que a linha rodou; o mutation score (PIT) diz se algum teste percebe quando a
        linha muda. O PIT usa só os testes rápidos (sem os <code>*IT</code>), então mede o quanto a
        base da pirâmide protege a regra de negócio. Meta: ≥ {MUTACAO_MINIMA}% em pedidos,
        pagamentos e catálogo.
        {medicoes.geradoEm || medicoes.commit ? ' Medido' : null}
        {medicoes.geradoEm ? (
          <> em {medicoes.geradoEm.replace('T', ' ').replace('Z', ' UTC')}</>
        ) : null}
        {medicoes.commit ? (
          <>
            {' '}
            no commit{' '}
            <a
              href={`${REPOSITORY_URL}/commit/${medicoes.commit}`}
              target="_blank"
              rel="noreferrer"
            >
              <code>{medicoes.commit.slice(0, 7)}</code>
            </a>
          </>
        ) : null}
        {medicoes.geradoEm || medicoes.commit ? '.' : null}
      </p>
      {enganosos.length > 0 ? (
        <div className="alert alert--warn" role="note" aria-label="Cobertura enganosa">
          <strong>Cobertura enganosa:</strong> {enganosos.map((m) => m.modulo).join(', ')}{' '}
          {enganosos.length === 1 ? 'tem' : 'têm'} cobertura alta e mutation score bem menor: as
          linhas rodam nos testes de integração, mas nenhum teste rápido confere o resultado.
        </div>
      ) : null}
      <div
        className="table-scroll card"
        role="region"
        aria-label="Cobertura e mutação por módulo"
        tabIndex={0}
      >
        <table className="tabela-qualidade">
          <caption className="sr-only">Cobertura de linhas e ramos e mutation score</caption>
          <thead>
            <tr>
              <th scope="col">Módulo</th>
              <th scope="col">Linhas</th>
              <th scope="col">Ramos</th>
              <th scope="col">Mutation score</th>
              <th scope="col">Força dos testes</th>
              <th scope="col">Mutantes</th>
            </tr>
          </thead>
          <tbody>
            {medicoes.modulos.map((m) => (
              <tr key={m.modulo}>
                <th scope="row">
                  <code>{m.modulo}</code>
                </th>
                <td>
                  <Barra valor={m.linhas} alerta={m.linhas !== undefined && m.linhas < 80} />
                </td>
                <td className="num">{pct(m.ramos)}</td>
                <td>
                  <Barra
                    valor={m.mutacao?.score}
                    alerta={m.mutacao !== undefined && m.mutacao.score < MUTACAO_MINIMA}
                  />
                </td>
                <td className="num">{pct(m.mutacao?.forca)}</td>
                <td className="num">
                  {m.mutacao ? `${m.mutacao.mortos} de ${m.mutacao.total}` : '—'}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {abaixo.length > 0 ? (
        <p className="muted">
          Abaixo de {MUTACAO_MINIMA}%: {abaixo.map((m) => m.modulo).join(', ')}.
        </p>
      ) : null}
      {comMutacao.map((m) => (
        <Sobreviventes key={m.modulo} m={m} />
      ))}
    </>
  );
}
