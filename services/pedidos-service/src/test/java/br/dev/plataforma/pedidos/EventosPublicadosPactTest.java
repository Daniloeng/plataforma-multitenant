package br.dev.plataforma.pedidos;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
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
import br.dev.plataforma.contracts.pedidos.PedidoCancelado;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.contracttesting.Eventos;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.outbox.Outbox;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Verifica o pact que Pagamentos gravou para os eventos de pedido
 * (pacts/pagamentos-service-pedidos-service.json): os eventos vêm do {@link PedidoService} de
 * verdade, com banco e outbox dublês (ADR-0019).
 */
@Provider("pedidos-service")
@Consumer("pagamentos-service")
@PactFolder("../../pacts")
class EventosPublicadosPactTest {

  static final TenantId TENANT = TenantId.of("loja-pact");

  final MongoOperations mongo = mock(MongoOperations.class);
  final Outbox outbox = mock(Outbox.class);
  final PedidoService service = new PedidoService(mongo, outbox, Clock.systemUTC());

  @BeforeEach
  void alvo(PactVerificationContext context) {
    context.setTarget(new MessageTestTarget(List.of(getClass().getPackageName())));
    // O MongoDB carimba o tenant (callback da plataforma) e a versão (@Version) ao gravar.
    when(mongo.insert(any(PedidoDocument.class)))
        .thenAnswer(
            i -> {
              PedidoDocument doc = i.getArgument(0);
              doc.setTenantId(TENANT.value());
              ReflectionTestUtils.setField(doc, "version", 0L);
              return doc;
            });
    when(mongo.save(any(PedidoDocument.class))).thenAnswer(i -> i.getArgument(0));
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaMensagem(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @State("o cliente cli-bruno fez o pedido ped-pact-1 de 2 itens")
  void estadoPedidoFeito() {
    ProdutoLocal cha = new ProdutoLocal(TENANT.value(), "prd-1");
    cha.aplicarProduto("CHA-MAT-250", "Chá mate 250 g", true, 1);
    cha.aplicarPreco("CHA-MAT-250", 1890, "BRL", 1);
    when(mongo.find(any(Query.class), eq(ProdutoLocal.class))).thenReturn(List.of(cha));
    TenantContext.callAsUnchecked(
        TENANT,
        () ->
            service.criar(
                "cli-bruno",
                "pact-chave-0001",
                new NovoPedido(List.of(new NovoPedido.Item("prd-1", 2)))));
  }

  @State("o cliente cli-bruno cancelou o pedido ped-pact-1")
  void estadoPedidoCancelado() {
    PedidoDocument doc =
        new PedidoDocument(
            "ped-pact-1",
            "cli-bruno",
            "pact-chave-0001",
            "hash",
            List.of(new PedidoDocument.Item("prd-1", "CHA-MAT-250", "Chá mate 250 g", 2, 1890)),
            3780,
            "BRL",
            Instant.parse("2026-12-07T10:00:00Z"));
    doc.setTenantId(TENANT.value());
    ReflectionTestUtils.setField(doc, "version", 0L);
    when(mongo.findOne(any(Query.class), eq(PedidoDocument.class))).thenReturn(doc);
    TenantContext.callAsUnchecked(TENANT, () -> service.cancelar("ped-pact-1", "cli-bruno"));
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

  @PactVerifyProvider("pedido.criado")
  MessageAndMetadata pedidoCriado() {
    return publicado(PedidoCriado.class);
  }

  @PactVerifyProvider("pedido.cancelado")
  MessageAndMetadata pedidoCancelado() {
    return publicado(PedidoCancelado.class);
  }
}
