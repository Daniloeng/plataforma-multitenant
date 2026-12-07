package br.dev.plataforma.tenants;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Consumer;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring6.Spring6MockMvcTestTarget;
import br.dev.plataforma.contracts.tenants.NivelIsolamento;
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracttesting.ProvedorHttp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Verifica o pact que o frontend gravou para o cadastro de tenants
 * (pacts/frontend-tenant-service.json): API administrativa, sem X-Tenant-Id, chamada pelo {@code
 * admin} através do gateway simulado (ADR-0019).
 */
@Provider("tenant-service")
@Consumer("frontend")
@PactFolder("../../pacts")
class FrontendPactTest {

  static final Instant EM = Instant.parse("2026-11-22T10:30:45Z");

  final TenantService service = mock(TenantService.class);

  static TenantView valeVerde(NivelIsolamento nivel) {
    return new TenantView(
        "atacado-vale-verde", "Atacado Vale Verde", Plano.EMPRESARIAL, nivel, true, EM, 3);
  }

  @BeforeEach
  void alvo(PactVerificationContext context) {
    Spring6MockMvcTestTarget alvo = new Spring6MockMvcTestTarget();
    alvo.setMockMvc(
        ProvedorHttp.mockMvc(
            List.of(new TenantController(service, mock(PulsarNamespaces.class))),
            List.of(new ApiErrors()),
            List.of("/api/v1/tenants", "/api/v1/tenants/**")));
    context.setTarget(alvo);
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaInteracao(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @State("o tenant atacado-vale-verde existe no nível BRIDGE")
  void valeVerdeEmBridge() {
    when(service.list(isNull(), anyInt()))
        .thenReturn(new TenantView.Page(List.of(valeVerde(NivelIsolamento.BRIDGE)), null));
    when(service.promote("atacado-vale-verde", NivelIsolamento.SILO))
        .thenReturn(valeVerde(NivelIsolamento.SILO));
  }

  @State("o tenant mercado-pact não existe")
  void mercadoPactLivre() {
    when(service.create(eq(new NewTenant("mercado-pact", "Mercado Pact", Plano.GRATUITO, null))))
        .thenReturn(
            new TenantView(
                "mercado-pact", "Mercado Pact", Plano.GRATUITO, NivelIsolamento.POOL, true, EM, 0));
  }
}
