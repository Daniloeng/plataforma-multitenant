import { CATALOG } from '../architecture/sources';
import type { EventDefinition } from '../architecture/catalog';
import { CoberturaMutacao } from '../components/qualidade/CoberturaMutacao';
import { ContratosStatus } from '../components/qualidade/ContratosStatus';
import { PiramideTestes } from '../components/qualidade/PiramideTestes';
import {
  CriteriosGoNoGo,
  CronogramaQa,
  DefinitionOfDone,
} from '../components/qualidade/PlanoQualidade';
import { Riscos } from '../components/qualidade/Riscos';
import { CURRENT_DAY, REPOSITORY_URL } from '../data/roadmap';
import { coberturaDosEventos, type PactResumo } from '../qualidade/contratos';
import type { Estrategia, Inventario, Medicoes, SecaoDoD } from '../qualidade/estrategia';
import { DEFINITION_OF_DONE, ESTRATEGIA, INVENTARIO, MEDICOES, PACTS } from '../qualidade/sources';

interface Props {
  estrategia?: Estrategia;
  /** null: inventário ausente (undefined usa o do repositório). */
  inventario?: Inventario | null;
  definitionOfDone?: readonly SecaoDoD[];
  /** null: medições ausentes (undefined usa as do repositório). */
  medicoes?: Medicoes | null;
  pacts?: readonly PactResumo[];
  eventos?: readonly EventDefinition[];
  diaAtual?: number;
}

const formato = new Intl.NumberFormat('pt-BR');

/** Página Qualidade: estratégia de testes lida em build time de docs/qualidade. */
export function QualidadePage({
  estrategia = ESTRATEGIA,
  inventario = INVENTARIO,
  definitionOfDone = DEFINITION_OF_DONE,
  medicoes = MEDICOES,
  pacts = PACTS,
  eventos = CATALOG.events,
  diaAtual = CURRENT_DAY,
}: Props) {
  const altos = estrategia.riscos.filter((r) => r.prioridade === 'alta');
  const comLacuna = estrategia.riscos.filter((r) => r.lacuna);
  const atendidos = estrategia.criterios.filter((c) => c.situacao === 'atendido').length;

  return (
    <>
      <p className="page-intro">
        Estratégia de testes baseada em risco (versão {estrategia.versao}, atualizada em{' '}
        {estrategia.atualizadaEm}). O texto completo está em{' '}
        <a
          href={`${REPOSITORY_URL}/blob/main/docs/qualidade/estrategia-de-testes.md`}
          target="_blank"
          rel="noreferrer"
        >
          docs/qualidade
        </a>
        .
      </p>
      {estrategia.problemas.length > 0 ? (
        <div className="alert" role="alert">
          <strong>Problemas na estratégia:</strong>
          <ul>
            {estrategia.problemas.map((p) => (
              <li key={p}>{p}</li>
            ))}
          </ul>
        </div>
      ) : null}

      <section className="section" aria-labelledby="resumo-qualidade-title">
        <h2 id="resumo-qualidade-title">Resumo</h2>
        <div className="card summary">
          <div>
            <span className="summary__label">Testes automatizados</span>
            <strong className="num">{inventario ? formato.format(inventario.total) : '—'}</strong>
          </div>
          <div>
            <span className="summary__label">Riscos de prioridade alta</span>
            <strong className="num">
              {altos.length} de {estrategia.riscos.length}
            </strong>
          </div>
          <div>
            <span className="summary__label">Riscos com lacuna aberta</span>
            <strong className="num">{comLacuna.length}</strong>
          </div>
          <div>
            <span className="summary__label">Critérios go/no-go atendidos</span>
            <strong className="num">
              {atendidos} de {estrategia.criterios.length}
            </strong>
          </div>
        </div>
      </section>

      <PiramideTestes inventario={inventario} />
      <CoberturaMutacao medicoes={medicoes} />
      <ContratosStatus pacts={pacts} eventos={coberturaDosEventos(eventos, pacts)} />
      <Riscos riscos={estrategia.riscos} />
      <CriteriosGoNoGo criterios={estrategia.criterios} />
      <DefinitionOfDone secoes={definitionOfDone} />
      <CronogramaQa etapas={estrategia.cronograma} diaAtual={diaAtual} />
    </>
  );
}
