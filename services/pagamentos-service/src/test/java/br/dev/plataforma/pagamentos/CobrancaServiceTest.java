package br.dev.plataforma.pagamentos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.dev.plataforma.contracts.EventCatalog;
import br.dev.plataforma.contracts.pagamentos.PagamentoAprovado;
import br.dev.plataforma.contracts.pagamentos.PagamentoEstornado;
import br.dev.plataforma.contracts.pagamentos.PagamentoRecusado;
import br.dev.plataforma.contracts.pedidos.MotivoCancelamento;
import br.dev.plataforma.contracts.pedidos.PedidoCancelado;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.outbox.Outbox;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Regras de dinheiro da saga sem infraestrutura: o MongoDB e o outbox são dublês do Mockito (a
 * consulta em si e a transação são provadas no {@code PagamentosServiceIT}); o gateway é um falso
 * que conta as chamadas. O dublê do banco guarda o último pagamento gravado, para simular a
 * reentrega do mesmo evento.
 */
class CobrancaServiceTest {

  private static final TenantId TENANT = TenantId.of("acme");
  private static final String PEDIDO = "ped-1";
  // Nanossegundos de propósito: o serviço trunca para milissegundos (precisão do Avro e do Mongo).
  private static final Instant RELOGIO = Instant.parse("2026-12-07T10:00:00.123456789Z");
  private static final Instant AGORA = Instant.parse("2026-12-07T10:00:00.123Z");

  private final MongoOperations mongo = mock(MongoOperations.class);
  private final Outbox outbox = mock(Outbox.class);
  private final GatewayFalso gateway = new GatewayFalso();
  private final CobrancaService service =
      new CobrancaService(mongo, outbox, gateway, Clock.fixed(RELOGIO, ZoneOffset.UTC));

  private final List<Lancamento> ledger = new ArrayList<>();
  private PagamentoDocument noBanco;

  @BeforeEach
  void dubleDoBanco() {
    when(mongo.findOne(any(Query.class), eq(PagamentoDocument.class))).thenAnswer(inv -> noBanco);
    doAnswer(
            inv -> {
              Object doc = inv.getArgument(0);
              // Papel do TenantGuard: o tenant vem do contexto, nunca do código de negócio.
              if (doc instanceof PagamentoDocument p) {
                p.setTenantId(TenantContext.require().value());
                noBanco = p;
              } else if (doc instanceof Lancamento l) {
                l.setTenantId(TenantContext.require().value());
                ledger.add(l);
              }
              return doc;
            })
        .when(mongo)
        .insert(any(Object.class));
    doAnswer(inv -> noBanco = inv.getArgument(0)).when(mongo).save(any(PagamentoDocument.class));
  }

  @Test
  void capturaEEstornoLancamParesDeMesmoValorComSomaZero() {
    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));
    noTenant(() -> service.cancelar(pedidoCancelado()));

    assertThat(ledger)
        .extracting(Lancamento::getConta, Lancamento::getNatureza, Lancamento::getValorCentavos)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                Lancamento.Conta.CAIXA_GATEWAY, Lancamento.Natureza.DEBITO, 1_500L),
            org.assertj.core.groups.Tuple.tuple(
                Lancamento.Conta.RECEITA_TENANT, Lancamento.Natureza.CREDITO, 1_500L),
            org.assertj.core.groups.Tuple.tuple(
                Lancamento.Conta.ESTORNOS, Lancamento.Natureza.DEBITO, 1_500L),
            org.assertj.core.groups.Tuple.tuple(
                Lancamento.Conta.CAIXA_GATEWAY, Lancamento.Natureza.CREDITO, 1_500L));
    long debitos = soma(Lancamento.Natureza.DEBITO);
    long creditos = soma(Lancamento.Natureza.CREDITO);
    assertThat(debitos - creditos).isZero();
    assertThat(ledger)
        .allSatisfy(
            l -> {
              assertThat(l.getPagamentoId()).isEqualTo(noBanco.getId());
              assertThat(l.getPedidoId()).isEqualTo(PEDIDO);
              assertThat(l.getMoeda()).isEqualTo("BRL");
              assertThat(l.getOcorridoEm()).isEqualTo(AGORA);
              assertThat(l.getTenantId()).isEqualTo("acme");
            });
    assertThat(ledger).extracting(Lancamento::getId).doesNotHaveDuplicates().doesNotContainNull();
    assertThat(noBanco.getStatus()).isEqualTo(StatusPagamento.ESTORNADO);
  }

  @Test
  void cobrancaRepetidaChamaOGatewayUmaVezSo() {
    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));
    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));

    assertThat(gateway.chamadas).hasSize(1);
    assertThat(ledger).hasSize(2);
    verify(outbox).append(any(SpecificRecord.class), anyString());
  }

  @Test
  void cobrancaRecusadaRepetidaTambemNaoChamaOGatewayDeNovo() {
    gateway.aprovar = false;
    noTenant(() -> service.cobrar(pedidoCriado(9_000L)));
    noTenant(() -> service.cobrar(pedidoCriado(9_000L)));

    assertThat(gateway.chamadas).hasSize(1);
    verify(outbox).append(any(SpecificRecord.class), anyString());
  }

  @Test
  void consultaOPagamentoDoPedidoSoNoTenantDoContexto() {
    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongo).findOne(query.capture(), eq(PagamentoDocument.class));
    String filtro = query.getValue().getQueryObject().toJson();
    assertThat(filtro).contains("\"tenantId\": \"acme\"").contains("\"pedidoId\": \"ped-1\"");
  }

  @Test
  void aprovadoGravaPagamentoEPublicaPagamentoAprovadoComPedidoComoAgregado() {
    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));

    assertThat(gateway.chamadas).containsExactly("acme:ped-1|1500|BRL");
    assertThat(noBanco.getStatus()).isEqualTo(StatusPagamento.APROVADO);
    assertThat(noBanco.getClienteId()).isEqualTo("cli-1");
    assertThat(noBanco.getCriadoEm()).isEqualTo(AGORA);
    assertThat(noBanco.getId()).isNotBlank();

    PagamentoAprovado evento = unicoEvento(PagamentoAprovado.class);
    assertThat(evento.getTenantId()).isEqualTo("acme");
    assertThat(evento.getPagamentoId()).isEqualTo(noBanco.getId());
    assertThat(evento.getPedidoId()).isEqualTo(PEDIDO);
    assertThat(evento.getValorCentavos()).isEqualTo(1_500L);
    assertThat(evento.getMoeda()).isEqualTo("BRL");
    assertThat(evento.getChaveIdempotencia()).isEqualTo("acme:ped-1");
    assertThat(evento.getOccurredAt()).isEqualTo(AGORA);
    assertThat(evento.getEventId()).isNotNull();
    assertThat(EventCatalog.defaultCatalog().of(PagamentoAprovado.class).topic())
        .endsWith("pagamento.aprovado.v1");
  }

  @Test
  void recusadoNaoLancaNoLedgerEPublicaPagamentoRecusadoComMotivo() {
    gateway.aprovar = false;
    noTenant(() -> service.cobrar(pedidoCriado(9_000L)));

    assertThat(ledger).isEmpty();
    assertThat(noBanco.getStatus()).isEqualTo(StatusPagamento.RECUSADO);
    PagamentoRecusado evento = unicoEvento(PagamentoRecusado.class);
    assertThat(evento.getMotivo()).isEqualTo("limite excedido");
    assertThat(evento.getPagamentoId()).isEqualTo(noBanco.getId());
    assertThat(evento.getPedidoId()).isEqualTo(PEDIDO);
    assertThat(evento.getTenantId()).isEqualTo("acme");
    assertThat(evento.getOccurredAt()).isEqualTo(AGORA);
    assertThat(evento.getEventId()).isNotNull();
  }

  @Test
  void cancelamentoAntesDaCobrancaDeixaMarcaQueImpedeACobranca() {
    noTenant(() -> service.cancelar(pedidoCancelado()));

    assertThat(noBanco.isPedidoCancelado()).isTrue();
    assertThat(noBanco.cobrado()).isFalse();
    assertThat(noBanco.getPedidoId()).isEqualTo(PEDIDO);
    assertThat(noBanco.getCriadoEm()).isEqualTo(AGORA);
    verify(outbox, never()).append(any(), any());

    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));

    assertThat(gateway.chamadas).isEmpty();
    assertThat(ledger).isEmpty();
    verify(outbox, never()).append(any(), any());
  }

  @Test
  void estornoPublicaPagamentoEstornadoComValorCapturado() {
    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));
    noTenant(() -> service.cancelar(pedidoCancelado()));

    ArgumentCaptor<SpecificRecord> eventos = ArgumentCaptor.forClass(SpecificRecord.class);
    verify(outbox, org.mockito.Mockito.times(2)).append(eventos.capture(), eq(PEDIDO));
    PagamentoEstornado estorno = (PagamentoEstornado) eventos.getAllValues().get(1);
    assertThat(estorno.getPagamentoId()).isEqualTo(noBanco.getId());
    assertThat(estorno.getPedidoId()).isEqualTo(PEDIDO);
    assertThat(estorno.getValorCentavos()).isEqualTo(1_500L);
    assertThat(estorno.getMoeda()).isEqualTo("BRL");
    assertThat(estorno.getTenantId()).isEqualTo("acme");
    assertThat(estorno.getOccurredAt()).isEqualTo(AGORA);
    assertThat(estorno.getEventId()).isNotNull();
    assertThat(noBanco.isPedidoCancelado()).isTrue();
  }

  @Test
  void cancelamentoRepetidoNaoEstornaDuasVezes() {
    noTenant(() -> service.cobrar(pedidoCriado(1_500L)));
    noTenant(() -> service.cancelar(pedidoCancelado()));
    noTenant(() -> service.cancelar(pedidoCancelado()));

    assertThat(ledger).hasSize(4);
    verify(outbox, org.mockito.Mockito.times(2)).append(any(), any());
    verify(mongo).save(any(PagamentoDocument.class));
  }

  @Test
  void cancelarPagamentoRecusadoGuardaAMarcaSemEstornoNemEvento() {
    gateway.aprovar = false;
    noTenant(() -> service.cobrar(pedidoCriado(9_000L)));
    noTenant(() -> service.cancelar(pedidoCancelado()));

    verify(mongo).save(noBanco);
    assertThat(noBanco.isPedidoCancelado()).isTrue();
    assertThat(noBanco.getStatus()).isEqualTo(StatusPagamento.RECUSADO);
    assertThat(ledger).isEmpty();
    verify(outbox).append(any(PagamentoRecusado.class), eq(PEDIDO));
    verify(outbox, never()).append(any(PagamentoEstornado.class), any());
  }

  @Test
  void chaveDeIdempotenciaJuntaTenantEPedido() {
    assertThat(CobrancaService.chave("acme", "ped-9")).isEqualTo("acme:ped-9");
  }

  // ---- apoio ----

  private <T extends SpecificRecord> T unicoEvento(Class<T> tipo) {
    ArgumentCaptor<SpecificRecord> evento = ArgumentCaptor.forClass(SpecificRecord.class);
    verify(outbox).append(evento.capture(), eq(PEDIDO));
    assertThat(evento.getValue()).isInstanceOf(tipo);
    return tipo.cast(evento.getValue());
  }

  private long soma(Lancamento.Natureza natureza) {
    return ledger.stream()
        .filter(l -> l.getNatureza() == natureza)
        .mapToLong(Lancamento::getValorCentavos)
        .sum();
  }

  private static void noTenant(Runnable acao) {
    TenantContext.runAs(TENANT, acao);
  }

  private static PedidoCriado pedidoCriado(long total) {
    return PedidoCriado.newBuilder()
        .setEventId(UUID.randomUUID())
        .setTenantId(TENANT.value())
        .setOccurredAt(AGORA)
        .setPedidoId(PEDIDO)
        .setClienteId("cli-1")
        .setItens(List.of())
        .setTotalCentavos(total)
        .setMoeda("BRL")
        .build();
  }

  private static PedidoCancelado pedidoCancelado() {
    return PedidoCancelado.newBuilder()
        .setEventId(UUID.randomUUID())
        .setTenantId(TENANT.value())
        .setOccurredAt(AGORA)
        .setPedidoId(PEDIDO)
        .setMotivo(MotivoCancelamento.SOLICITADO_PELO_CLIENTE)
        .build();
  }

  /** Adquirente falso: aprova ou recusa conforme o teste e registra cada chamada. */
  private static final class GatewayFalso implements GatewayPagamento {
    boolean aprovar = true;
    final List<String> chamadas = new ArrayList<>();

    @Override
    public Resultado autorizarECapturar(String chaveIdempotencia, long centavos, String moeda) {
      chamadas.add(chaveIdempotencia + "|" + centavos + "|" + moeda);
      return aprovar ? new Resultado(true, null) : new Resultado(false, "limite excedido");
    }
  }
}
