package br.dev.plataforma.pedidos;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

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
import br.dev.plataforma.contracts.pagamentos.PagamentoRecusado;
import br.dev.plataforma.contracttesting.Assinaturas;
import br.dev.plataforma.contracttesting.Eventos;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Contrato de Pedidos como consumidor dos eventos de pagamento
 * (pacts/pedidos-service-pagamentos-service.json): o lado de Pedidos da saga só precisa do pedido,
 * do pagamento e, na recusa, do motivo (ADR-0006, ADR-0019).
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(
    providerName = "pagamentos-service",
    providerType = ProviderType.ASYNCH,
    pactVersion = PactSpecVersion.V4)
class PagamentoEventosPactTest {

  static final String EVENTO = "0b0e4a8e-7d3c-4b4b-9b6e-2f3c4d5e6f70";
  static final String MOTIVO = "Valor acima do limite de aprovação do gateway simulado.";

  PedidoService pedidos;
  Assinaturas assinaturas;

  @BeforeEach
  void preparar() {
    pedidos = mock(PedidoService.class);
    assinaturas = new Assinaturas();
    new PagamentoEventos()
        .pagamentoEventHandlers(assinaturas.subscriber(), pedidos)
        .afterSingletonsInstantiated();
  }

  static PactDslJsonBody pagamento() {
    return new PactDslJsonBody()
        .uuid("eventId", EVENTO)
        .stringValue("tenantId", "loja-pact")
        .stringType("pagamentoId", "pag-1")
        .stringValue("pedidoId", "ped-pact-1");
  }

  @Pact(consumer = "pedidos-service")
  V4Pact pagamentoAprovado(MessagePactBuilder builder) {
    return builder
        .given("o pedido ped-pact-1 de 3780 centavos está pendente e o cartão autoriza")
        .expectsToReceive("pagamento.aprovado")
        .withMetadata(Eventos.metadados(PagamentoAprovado.class, "pedidoId"))
        .withContent(pagamento())
        .toPact(V4Pact.class);
  }

  @Pact(consumer = "pedidos-service")
  V4Pact pagamentoRecusado(MessagePactBuilder builder) {
    return builder
        .given("o pedido ped-pact-1 está pendente com total acima do limite do gateway")
        .expectsToReceive("pagamento.recusado")
        .withMetadata(Eventos.metadados(PagamentoRecusado.class, "pedidoId"))
        .withContent(pagamento().stringType("motivo", MOTIVO))
        .toPact(V4Pact.class);
  }

  @Pact(consumer = "pedidos-service")
  V4Pact pagamentoEstornado(MessagePactBuilder builder) {
    return builder
        .given("o pedido ped-pact-1 foi pago e depois cancelado pelo cliente")
        .expectsToReceive("pagamento.estornado")
        .withMetadata(Eventos.metadados(PagamentoEstornado.class, "pedidoId"))
        .withContent(pagamento())
        .toPact(V4Pact.class);
  }

  @Test
  @PactTestFor(pactMethod = "pagamentoAprovado")
  void aprovadoConfirmaOPedido(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(mensagens.get(0).contentsAsString(), PagamentoAprovado.class);

    verify(pedidos).confirmarPagamento("ped-pact-1", "pag-1");
  }

  @Test
  @PactTestFor(pactMethod = "pagamentoRecusado")
  void recusadoCancelaOPedidoComOMotivo(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(mensagens.get(0).contentsAsString(), PagamentoRecusado.class);

    verify(pedidos).recusarPagamento("ped-pact-1", MOTIVO);
  }

  @Test
  @PactTestFor(pactMethod = "pagamentoEstornado")
  void estornadoEntraNaLinhaDoTempo(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(mensagens.get(0).contentsAsString(), PagamentoEstornado.class);

    verify(pedidos).registrarEstorno("ped-pact-1", "pag-1");
  }
}
