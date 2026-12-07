package br.dev.plataforma.pagamentos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import au.com.dius.pact.consumer.MessagePactBuilder;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.consumer.junit5.ProviderType;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Interaction;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import br.dev.plataforma.contracts.pagamentos.PagamentoAprovado;
import br.dev.plataforma.contracts.pagamentos.PagamentoEstornado;
import br.dev.plataforma.contracts.pedidos.PedidoCancelado;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.contracttesting.Assinaturas;
import br.dev.plataforma.contracttesting.Eventos;
import br.dev.plataforma.spring.outbox.Outbox;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Contrato de Pagamentos como consumidor dos eventos de pedido
 * (pacts/pagamentos-service-pedidos-service.json): a cobrança precisa do pedido, do cliente, do
 * total em centavos e da moeda; o cancelamento, só do pedido (ADR-0012, ADR-0019). O evento do pact
 * passa pela {@link CobrancaService} de verdade, com banco e outbox dublês.
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(
    providerName = "pedidos-service",
    providerType = ProviderType.ASYNCH,
    pactVersion = PactSpecVersion.V4)
class PedidoEventosPactTest {

  static final String EVENTO = "0b0e4a8e-7d3c-4b4b-9b6e-2f3c4d5e6f70";

  MongoOperations mongo;
  Outbox outbox;
  Assinaturas assinaturas;
  PagamentoDocument noBanco;
  final List<Lancamento> ledger = new ArrayList<>();

  @BeforeEach
  void preparar() {
    mongo = mock(MongoOperations.class);
    outbox = mock(Outbox.class);
    when(mongo.findOne(any(Query.class), eq(PagamentoDocument.class))).thenAnswer(i -> noBanco);
    doAnswer(
            i -> {
              Object doc = i.getArgument(0);
              // Papel do TenantGuard: o tenant vem do contexto.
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
    doAnswer(i -> noBanco = i.getArgument(0)).when(mongo).save(any(PagamentoDocument.class));
    GatewayPagamento aprova =
        (chave, centavos, moeda) -> new GatewayPagamento.Resultado(true, null);
    assinaturas = new Assinaturas();
    new PedidoEventos()
        .pedidoEventHandlers(
            assinaturas.subscriber(), new CobrancaService(mongo, outbox, aprova, Clock.systemUTC()))
        .afterSingletonsInstantiated();
  }

  @Pact(consumer = "pagamentos-service")
  V4Pact pedidoCriado(MessagePactBuilder builder) {
    return builder
        .given("o cliente cli-bruno fez o pedido ped-pact-1 de 2 itens")
        .expectsToReceive("pedido.criado")
        .withMetadata(Eventos.metadados(PedidoCriado.class, "pedidoId"))
        .withContent(
            new PactDslJsonBody()
                .uuid("eventId", EVENTO)
                .stringValue("tenantId", "loja-pact")
                .stringType("pedidoId", "ped-pact-1")
                .stringValue("clienteId", "cli-bruno")
                .integerType("totalCentavos", 3780)
                .stringType("moeda", "BRL"))
        .toPact(V4Pact.class);
  }

  @Pact(consumer = "pagamentos-service")
  V4Pact pedidoCancelado(MessagePactBuilder builder) {
    return builder
        .given("o cliente cli-bruno cancelou o pedido ped-pact-1")
        .expectsToReceive("pedido.cancelado")
        .withMetadata(Eventos.metadados(PedidoCancelado.class, "pedidoId"))
        .withContent(
            new PactDslJsonBody()
                .uuid("eventId", EVENTO)
                .stringValue("tenantId", "loja-pact")
                .stringType("pedidoId", "ped-pact-1"))
        .toPact(V4Pact.class);
  }

  SpecificRecord publicado() {
    ArgumentCaptor<SpecificRecord> evento = ArgumentCaptor.forClass(SpecificRecord.class);
    verify(outbox).append(evento.capture(), eq("ped-pact-1"));
    return evento.getValue();
  }

  @Test
  @PactTestFor(pactMethod = "pedidoCriado")
  void pedidoCriadoCobraOTotal(List<V4Interaction.AsynchronousMessage> mensagens) {
    PedidoCriado pedido =
        assinaturas.entregar(mensagens.get(0).contentsAsString(), PedidoCriado.class);

    assertThat(publicado())
        .isInstanceOfSatisfying(
            PagamentoAprovado.class,
            e -> {
              assertThat(e.getPedidoId()).isEqualTo("ped-pact-1");
              assertThat(e.getValorCentavos()).isEqualTo(pedido.getTotalCentavos());
              assertThat(e.getTenantId()).isEqualTo("loja-pact");
            });
    assertThat(noBanco.getClienteId()).isEqualTo("cli-bruno");
    assertThat(ledger).hasSize(2);
  }

  @Test
  @PactTestFor(pactMethod = "pedidoCancelado")
  void pedidoCanceladoDepoisDaCobrancaEstorna(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(
        "{\"tenantId\":\"loja-pact\",\"pedidoId\":\"ped-pact-1\",\"clienteId\":\"cli-bruno\","
            + "\"totalCentavos\":3780,\"moeda\":\"BRL\"}",
        PedidoCriado.class);

    assinaturas.entregar(mensagens.get(0).contentsAsString(), PedidoCancelado.class);

    ArgumentCaptor<SpecificRecord> eventos = ArgumentCaptor.forClass(SpecificRecord.class);
    verify(outbox, org.mockito.Mockito.times(2)).append(eventos.capture(), eq("ped-pact-1"));
    assertThat(eventos.getAllValues().get(1)).isInstanceOf(PagamentoEstornado.class);
  }
}
