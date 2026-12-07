package br.dev.plataforma.contracttesting;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.dev.plataforma.spring.tenancy.TenantContext;
import br.dev.plataforma.spring.web.Caller;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class ProvedorHttpTest {

  /** Controller de teste: devolve quem chamou, o tenant do contexto e uma data. */
  @RestController
  static class Eco {
    @GetMapping("/api/v1/eco")
    Map<String, Object> eco(Caller caller) {
      return Map.of(
          "usuario", caller.usuario(),
          "papeis", List.copyOf(caller.papeis()),
          "cliente", String.valueOf(caller.clienteId()),
          "tenant", TenantContext.require().value(),
          "em", Instant.parse("2026-12-07T10:00:00Z"));
    }

    @GetMapping("/api/v1/admin/eco")
    Map<String, Object> admin(Caller caller) {
      return Map.of("usuario", caller.usuario());
    }
  }

  private final MockMvc mvc =
      ProvedorHttp.mockMvc(List.of(new Eco()), List.of(), List.of("/api/v1/admin/**"));

  @Test
  void tokenDeDemonstracaoViraOsCabecalhosDoGateway() throws Exception {
    mvc.perform(
            get("/api/v1/eco")
                .header("Authorization", "Bearer demo-bruno")
                .header("X-Tenant-Id", "farmaceutica-boa-saude")
                .header("X-Papeis", "plataforma-admin"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.usuario").value("bruno"))
        .andExpect(jsonPath("$.papeis[0]").value("comprador"))
        .andExpect(jsonPath("$.cliente").value("cli-bruno"))
        .andExpect(jsonPath("$.tenant").value("farmaceutica-boa-saude"))
        .andExpect(jsonPath("$.em").value("2026-12-07T10:00:00Z"));
  }

  @Test
  void semClienteParaQuemNaoEhComprador() throws Exception {
    mvc.perform(
            get("/api/v1/eco")
                .header("Authorization", "Bearer demo-ana")
                .header("X-Tenant-Id", "distribuidora-aurora")
                .header("X-Cliente-Id", "cli-forjado"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.papeis[0]").value("gestor-tenant"))
        .andExpect(jsonPath("$.cliente").value("null"));
  }

  @Test
  void tenantQueNaoEhDoUsuarioDa403() throws Exception {
    mvc.perform(
            get("/api/v1/eco")
                .header("Authorization", "Bearer demo-bruno")
                .header("X-Tenant-Id", "distribuidora-aurora"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.type").value("https://plataforma.dev.br/problemas/acesso-negado"));
    mvc.perform(
            get("/api/v1/eco")
                .header("Authorization", "Bearer demo-admin")
                .header("X-Tenant-Id", "qualquer-um"))
        .andExpect(status().isOk());
  }

  @Test
  void tokenDesconhecidoOuAusenteDa401() throws Exception {
    mvc.perform(get("/api/v1/eco").header("Authorization", "Bearer outro"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/eco")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/eco").header("Authorization", "Basic x"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void tenantContinuaObrigatorioForaDasExcecoes() throws Exception {
    mvc.perform(get("/api/v1/eco").header("Authorization", "Bearer demo-ana"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/admin/eco").header("Authorization", "Bearer demo-admin"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.usuario").value("admin"));
  }
}
