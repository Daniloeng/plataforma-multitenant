package br.dev.plataforma.catalogo;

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
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracts.tenants.TenantAlterado;
import br.dev.plataforma.contracts.tenants.TenantCriado;
import br.dev.plataforma.contracttesting.Assinaturas;
import br.dev.plataforma.contracttesting.Eventos;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;

/**
 * Contrato do catálogo como consumidor dos eventos de tenant
 * (pacts/catalogo-service-tenant-service.json): o catálogo só precisa do tenant, do plano, da
 * situação e da versão. O tenant-service verifica o pact com os eventos que o código dele monta
 * (ADR-0019).
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(
    providerName = "tenant-service",
    providerType = ProviderType.ASYNCH,
    pactVersion = PactSpecVersion.V4)
class TenantEventosPactTest {

  MongoOperations mongo;
  Assinaturas assinaturas;

  @BeforeEach
  void preparar() {
    mongo = mock(MongoOperations.class);
    assinaturas = new Assinaturas();
    new TenantEventos()
        .tenantEventHandlers(assinaturas.subscriber(), mongo)
        .afterSingletonsInstantiated();
  }

  @Pact(consumer = "catalogo-service")
  V4Pact tenantCriado(MessagePactBuilder builder) {
    return builder
        .given("o tenant loja-pact foi cadastrado no plano PROFISSIONAL")
        .expectsToReceive("tenant.criado")
        .withMetadata(Eventos.metadados(TenantCriado.class, "tenantId"))
        .withContent(
            new PactDslJsonBody()
                .uuid("eventId", "0b0e4a8e-7d3c-4b4b-9b6e-2f3c4d5e6f70")
                .stringValue("tenantId", "loja-pact")
                .stringMatcher("plano", "GRATUITO|PROFISSIONAL|EMPRESARIAL", "PROFISSIONAL")
                .integerType("versao", 0))
        .toPact(V4Pact.class);
  }

  @Pact(consumer = "catalogo-service")
  V4Pact tenantAlterado(MessagePactBuilder builder) {
    return builder
        .given("o tenant loja-pact foi suspenso")
        .expectsToReceive("tenant.alterado")
        .withMetadata(Eventos.metadados(TenantAlterado.class, "tenantId"))
        .withContent(
            new PactDslJsonBody()
                .uuid("eventId", "0b0e4a8e-7d3c-4b4b-9b6e-2f3c4d5e6f70")
                .stringValue("tenantId", "loja-pact")
                .stringMatcher("plano", "GRATUITO|PROFISSIONAL|EMPRESARIAL", "PROFISSIONAL")
                .booleanValue("ativo", false)
                .integerType("versao", 1))
        .toPact(V4Pact.class);
  }

  @Test
  @PactTestFor(pactMethod = "tenantCriado")
  void tenantCriadoGravaOPlanoAtivo(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(mensagens.get(0).contentsAsString(), TenantCriado.class);

    ArgumentCaptor<TenantPlano> gravado = ArgumentCaptor.forClass(TenantPlano.class);
    verify(mongo).insert(gravado.capture());
    assertThat(gravado.getValue().getId()).isEqualTo("loja-pact");
    assertThat(gravado.getValue().getPlano()).isEqualTo(Plano.PROFISSIONAL);
    assertThat(gravado.getValue().isAtivo()).isTrue();
  }

  @Test
  @PactTestFor(pactMethod = "tenantAlterado")
  void tenantAlteradoGravaASuspensao(List<V4Interaction.AsynchronousMessage> mensagens) {
    assinaturas.entregar(mensagens.get(0).contentsAsString(), TenantAlterado.class);

    ArgumentCaptor<TenantPlano> gravado = ArgumentCaptor.forClass(TenantPlano.class);
    verify(mongo).insert(gravado.capture());
    assertThat(gravado.getValue().isAtivo()).isFalse();
    assertThat(gravado.getValue().getVersao()).isEqualTo(1);
  }
}
