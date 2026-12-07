package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;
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
import br.dev.plataforma.contracts.catalogo.PrecoAlterado;
import br.dev.plataforma.contracts.catalogo.ProdutoAlterado;
import br.dev.plataforma.contracttesting.Assinaturas;
import br.dev.plataforma.contracttesting.Eventos;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;

/**
 * Contrato de Pedidos como consumidor dos eventos do catálogo
 * (pacts/pedidos-service-catalogo-service.json): a cópia local precisa do produto, do SKU, do nome,
 * da situação, do preço em centavos e da versão (ADR-0010, ADR-0019).
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(
    providerName = "catalogo-service",
    providerType = ProviderType.ASYNCH,
    pactVersion = PactSpecVersion.V4)
class CatalogoEventosPactTest {

  static final String EVENTO = "0b0e4a8e-7d3c-4b4b-9b6e-2f3c4d5e6f70";

  MongoOperations mongo;
  Assinaturas assinaturas;

  @BeforeEach
  void preparar() {
    mongo = mock(MongoOperations.class);
    assinaturas = new Assinaturas();
    new CatalogoEventos()
        .catalogoEventHandlers(assinaturas.subscriber(), mongo)
        .afterSingletonsInstantiated();
  }

  @Pact(consumer = "pedidos-service")
  V4Pact produtoAlterado(MessagePactBuilder builder) {
    return builder
        .given("o produto CHA-MAT-250 foi cadastrado no tenant loja-pact")
        .expectsToReceive("produto.alterado")
        .withMetadata(Eventos.metadados(ProdutoAlterado.class, "produtoId"))
        .withContent(
            new PactDslJsonBody()
                .uuid("eventId", EVENTO)
                .stringValue("tenantId", "loja-pact")
                .stringType("produtoId", "prd-1")
                .stringValue("sku", "CHA-MAT-250")
                .stringValue("nome", "Chá mate 250 g")
                .booleanType("ativo", true)
                .integerType("versao", 1))
        .toPact(V4Pact.class);
  }

  @Pact(consumer = "pedidos-service")
  V4Pact precoAlterado(MessagePactBuilder builder) {
    return builder
        .given("o produto CHA-MAT-250 foi cadastrado no tenant loja-pact")
        .expectsToReceive("preco.alterado")
        .withMetadata(Eventos.metadados(PrecoAlterado.class, "produtoId"))
        .withContent(
            new PactDslJsonBody()
                .uuid("eventId", EVENTO)
                .stringValue("tenantId", "loja-pact")
                .stringType("produtoId", "prd-1")
                .stringValue("sku", "CHA-MAT-250")
                .integerType("precoCentavos", 1890)
                .stringType("moeda", "BRL")
                .integerType("versao", 1))
        .toPact(V4Pact.class);
  }

  ProdutoLocal gravado() {
    ArgumentCaptor<ProdutoLocal> produto = ArgumentCaptor.forClass(ProdutoLocal.class);
    verify(mongo).insert(produto.capture());
    return produto.getValue();
  }

  @Test
  @PactTestFor(pactMethod = "produtoAlterado")
  void produtoAlteradoCriaACopiaLocal(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(mensagens.get(0).contentsAsString(), ProdutoAlterado.class);

    ProdutoLocal produto = gravado();
    assertThat(produto.getProdutoId()).isEqualTo("prd-1");
    assertThat(produto.getSku()).isEqualTo("CHA-MAT-250");
    assertThat(produto.getNome()).isEqualTo("Chá mate 250 g");
    assertThat(produto.isAtivo()).isTrue();
    assertThat(produto.getVersaoProduto()).isEqualTo(1);
  }

  @Test
  @PactTestFor(pactMethod = "precoAlterado")
  void precoAlteradoGuardaOPrecoEmCentavos(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(mensagens.get(0).contentsAsString(), PrecoAlterado.class);

    ProdutoLocal produto = gravado();
    assertThat(produto.getPrecoCentavos()).isEqualTo(1890L);
    assertThat(produto.getMoeda()).isEqualTo("BRL");
    assertThat(produto.getVersaoPreco()).isEqualTo(1);
  }
}
