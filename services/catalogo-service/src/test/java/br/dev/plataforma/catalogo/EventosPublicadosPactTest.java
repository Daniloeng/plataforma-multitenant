package br.dev.plataforma.catalogo;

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
import br.dev.plataforma.contracts.catalogo.PrecoAlterado;
import br.dev.plataforma.contracts.catalogo.ProdutoAlterado;
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracttesting.Eventos;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.outbox.Outbox;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Verifica o pact que Pedidos gravou para os eventos do catálogo
 * (pacts/pedidos-service-catalogo-service.json): os eventos vêm do {@link ProdutoService} de
 * verdade, com banco e outbox dublês, e o tópico do catálogo de eventos (ADR-0019).
 */
@Provider("catalogo-service")
@Consumer("pedidos-service")
@PactFolder("../../pacts")
class EventosPublicadosPactTest {

  static final String TENANT = "loja-pact";

  final MongoOperations mongo = mock(MongoOperations.class);
  final Outbox outbox = mock(Outbox.class);
  final ProdutoService service =
      new ProdutoService(mongo, outbox, Clock.systemUTC(), new CatalogoProperties(Map.of()));

  @BeforeEach
  void alvo(PactVerificationContext context) {
    context.setTarget(new MessageTestTarget(List.of(getClass().getPackageName())));
    when(mongo.insert(any(ProdutoDocument.class)))
        .thenAnswer(
            i -> {
              ProdutoDocument d = i.getArgument(0);
              d.setTenantId(TENANT);
              return d;
            });
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaMensagem(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @State("o produto CHA-MAT-250 foi cadastrado no tenant loja-pact")
  void produtoCadastrado() {
    when(mongo.findOne(any(Query.class), eq(TenantPlano.class)))
        .thenReturn(new TenantPlano(TENANT, Plano.PROFISSIONAL, true, 1));
    TenantContext.runAs(
        TenantId.of(TENANT),
        () ->
            service.criar(
                new NovoProduto("CHA-MAT-250", "Chá mate 250 g", new Dinheiro(1890L, "BRL"))));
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

  @PactVerifyProvider("produto.alterado")
  MessageAndMetadata produtoAlterado() {
    return publicado(ProdutoAlterado.class);
  }

  @PactVerifyProvider("preco.alterado")
  MessageAndMetadata precoAlterado() {
    return publicado(PrecoAlterado.class);
  }
}
