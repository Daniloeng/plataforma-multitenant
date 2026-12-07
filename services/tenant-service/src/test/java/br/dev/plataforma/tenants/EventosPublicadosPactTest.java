package br.dev.plataforma.tenants;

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
import br.dev.plataforma.contracts.tenants.NivelIsolamento;
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracts.tenants.TenantAlterado;
import br.dev.plataforma.contracts.tenants.TenantCriado;
import br.dev.plataforma.contracttesting.Eventos;
import br.dev.plataforma.spring.outbox.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;

/**
 * Verifica o pact que o catálogo gravou para os eventos de tenant
 * (pacts/catalogo-service-tenant-service.json): os eventos vêm do {@link TenantService} de verdade,
 * com banco e outbox dublês (ADR-0019).
 */
@Provider("tenant-service")
@Consumer("catalogo-service")
@PactFolder("../../pacts")
class EventosPublicadosPactTest {

  final MongoOperations mongo = mock(MongoOperations.class);
  final Outbox outbox = mock(Outbox.class);
  final TenantService service = new TenantService(mongo, outbox, Clock.systemUTC());

  /** O MongoDB devolve o documento gravado com a versão nova (@Version). */
  static TenantDocument comVersao(TenantDocument d) {
    return new TenantDocument(
        d.id(),
        d.nome(),
        d.plano(),
        d.nivelIsolamento(),
        d.ativo(),
        d.criadoEm(),
        d.atualizadoEm(),
        d.version() == null ? 0L : d.version() + 1);
  }

  @BeforeEach
  void alvo(PactVerificationContext context) {
    context.setTarget(new MessageTestTarget(List.of(getClass().getPackageName())));
    when(mongo.insert(any(TenantDocument.class))).thenAnswer(i -> comVersao(i.getArgument(0)));
    when(mongo.save(any(TenantDocument.class))).thenAnswer(i -> comVersao(i.getArgument(0)));
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaMensagem(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @State("o tenant loja-pact foi cadastrado no plano PROFISSIONAL")
  void cadastrado() {
    service.create(new NewTenant("loja-pact", "Loja Pact", Plano.PROFISSIONAL, null));
  }

  @State("o tenant loja-pact foi suspenso")
  void suspenso() {
    Instant ontem = Instant.parse("2026-12-06T10:00:00Z");
    when(mongo.findById(eq("loja-pact"), eq(TenantDocument.class)))
        .thenReturn(
            new TenantDocument(
                "loja-pact",
                "Loja Pact",
                Plano.PROFISSIONAL,
                NivelIsolamento.POOL,
                true,
                ontem,
                ontem,
                0L));
    service.change("loja-pact", new TenantChange(null, null, null, false));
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

  @PactVerifyProvider("tenant.criado")
  MessageAndMetadata tenantCriado() {
    return publicado(TenantCriado.class);
  }

  @PactVerifyProvider("tenant.alterado")
  MessageAndMetadata tenantAlterado() {
    return publicado(TenantAlterado.class);
  }
}
