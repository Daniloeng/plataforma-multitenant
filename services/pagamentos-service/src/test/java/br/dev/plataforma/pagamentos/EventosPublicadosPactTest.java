package br.dev.plataforma.pagamentos;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import au.com.dius.pact.provider.MessageAndMetadata;
import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Consumer;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import br.dev.plataforma.contracts.pagamentos.PagamentoAprovado;
import br.dev.plataforma.contracts.pagamentos.PagamentoEstornado;
import br.dev.plataforma.contracts.pagamentos.PagamentoRecusado;
import br.dev.plataforma.contracts.pedidos.MotivoCancelamento;
import br.dev.plataforma.contracts.pedidos.PedidoCancelado;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.contracttesting.AvroJson;
import br.dev.plataforma.contracttesting.Eventos;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.outbox.Outbox;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Clock;
import java.util.List;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Verifica o pact que Pedidos gravou para os eventos de pagamento
 * (pacts/pedidos-service-pagamentos-service.json): os eventos vêm da {@link CobrancaService} de
 * verdade, com o gateway simulado (limite de R$ 1.000,00), banco e outbox dublês (ADR-0019).
 */
@Provider("pagamentos-service")
@Consumer("pedidos-service")
@PactFolder("../../pacts")
class EventosPublicadosPactTest {

  static final TenantId TENANT = TenantId.of("loja-pact");
  static final long LIMITE = 100_000L;

  final MongoOperations mongo = mock(MongoOperations.class);
  final Outbox outbox = mock(Outbox.class);
  final CobrancaService cobranca =
      new CobrancaService(
          mongo, outbox, new GatewaySimulado(new PagamentosProperties(LIMITE)), Clock.systemUTC());
  PagamentoDocument noBanco;

  @BeforeEach
  void alvo(PactVerificationContext context) {
    context.setTarget(new MessageTestTarget(List.of(getClass().getPackageName())));
    when(mongo.findOne(any(Query.class), eq(PagamentoDocument.class))).thenAnswer(i -> noBanco);
    doAnswer(
            i -> {
              Object doc = i.getArgument(0);
              // Papel do TenantGuard: o tenant vem do contexto.
              if (doc instanceof PagamentoDocument p) {
                p.setTenantId(TENANT.value());
                noBanco = p;
              } else if (doc instanceof Lancamento l) {
                l.setTenantId(TENANT.value());
              }
              return doc;
            })
        .when(mongo)
        .insert(any(Object.class));
    doAnswer(i -> noBanco = i.getArgument(0)).when(mongo).save(any(PagamentoDocument.class));
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaMensagem(PactVerificationContext context) {
    context.verifyInteraction();
  }

  void cobrar(long totalCentavos) {
    PedidoCriado pedido =
        AvroJson.fromJson(
            "{\"tenantId\":\"loja-pact\",\"pedidoId\":\"ped-pact-1\",\"clienteId\":\"cli-bruno\","
                + "\"totalCentavos\":"
                + totalCentavos
                + ",\"moeda\":\"BRL\"}",
            PedidoCriado.class);
    TenantContext.runAs(TENANT, () -> cobranca.cobrar(pedido));
  }

  @State("o pedido ped-pact-1 de 3780 centavos está pendente e o cartão autoriza")
  void autoriza() {
    cobrar(3780);
  }

  @State("o pedido ped-pact-1 está pendente com total acima do limite do gateway")
  void acimaDoLimite() {
    cobrar(LIMITE + 1);
  }

  @State("o pedido ped-pact-1 foi pago e depois cancelado pelo cliente")
  void pagoECancelado() {
    cobrar(3780);
    PedidoCancelado cancelado =
        AvroJson.fromJson(
            "{\"tenantId\":\"loja-pact\",\"pedidoId\":\"ped-pact-1\"}", PedidoCancelado.class);
    cancelado.setMotivo(MotivoCancelamento.SOLICITADO_PELO_CLIENTE);
    TenantContext.runAs(TENANT, () -> cobranca.cancelar(cancelado));
  }

  /** O evento do tipo pedido que o código publicou pelo outbox, com a chave do agregado. */
  MessageAndMetadata publicado(Class<? extends SpecificRecord> tipo) {
    ArgumentCaptor<SpecificRecord> eventos = ArgumentCaptor.forClass(SpecificRecord.class);
    ArgumentCaptor<String> chaves = ArgumentCaptor.forClass(String.class);
    verify(outbox, atLeastOnce()).append(eventos.capture(), chaves.capture());
    for (int i = 0; i < eventos.getAllValues().size(); i++) {
      if (tipo.isInstance(eventos.getAllValues().get(i))) {
        return Eventos.mensagem(eventos.getAllValues().get(i), chaves.getAllValues().get(i));
      }
    }
    throw new AssertionError("Nenhum " + tipo.getSimpleName() + " publicado");
  }

  @PactVerifyProvider("pagamento.aprovado")
  MessageAndMetadata pagamentoAprovado() {
    return publicado(PagamentoAprovado.class);
  }

  @PactVerifyProvider("pagamento.recusado")
  MessageAndMetadata pagamentoRecusado() {
    return publicado(PagamentoRecusado.class);
  }

  @PactVerifyProvider("pagamento.estornado")
  MessageAndMetadata pagamentoEstornado() {
    return publicado(PagamentoEstornado.class);
  }
}
