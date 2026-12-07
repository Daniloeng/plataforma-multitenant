package br.dev.plataforma.pagamentos;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.dev.plataforma.spring.web.CallerArgumentResolver;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Componente web sem banco: papéis exigidos, parâmetros e padrões repassados à consulta, e erros em
 * Problem Details. O filtro de {@code X-Tenant-Id} (400 sem tenant) e a leitura de verdade ficam no
 * {@code PagamentosServiceIT}.
 */
class PagamentoControllerTest {

  private final ConsultaService consultas = mock(ConsultaService.class);
  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(new PagamentoController(consultas))
          .setControllerAdvice(new ApiErrors())
          .setCustomArgumentResolvers(new CallerArgumentResolver())
          .build();

  @Test
  void compradorNaoVePagamentosNemLedger() throws Exception {
    for (String rota :
        List.of("/api/v1/pagamentos", "/api/v1/pagamentos/pag-1", "/api/v1/ledger/lancamentos")) {
      mvc.perform(get(rota).header("X-Papeis", "comprador"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.type").value(ApiErrors.BASE + "acesso-negado"));
    }
    verifyNoInteractions(consultas);
  }

  @Test
  void gestorListaComFiltrosELimitePadraoVinte() throws Exception {
    when(consultas.listar("ped-1", StatusPagamento.APROVADO, "c1", 20))
        .thenReturn(new Views.PaginaPagamentos(List.of(), "prox"));

    mvc.perform(
            get("/api/v1/pagamentos")
                .param("pedidoId", "ped-1")
                .param("status", "APROVADO")
                .param("cursor", "c1")
                .header("X-Papeis", "gestor-tenant"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.proximoCursor").value("prox"));
  }

  @Test
  void adminObtemUmPagamento() throws Exception {
    when(consultas.obter("pag-1"))
        .thenReturn(
            new Views.PagamentoView(
                "pag-1",
                "ped-1",
                "cli-1",
                StatusPagamento.APROVADO,
                new Dinheiro(1_500L, "BRL"),
                null,
                null,
                null));

    mvc.perform(get("/api/v1/pagamentos/pag-1").header("X-Papeis", "plataforma-admin"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.valor.centavos").value(1500));
  }

  @Test
  void pagamentoInexistenteDa404EmProblemDetails() throws Exception {
    when(consultas.obter("pag-9")).thenThrow(new NaoEncontrado("pag-9"));

    mvc.perform(get("/api/v1/pagamentos/pag-9").header("X-Papeis", "gestor-tenant"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.type").value(ApiErrors.BASE + "nao-encontrado"));
  }

  @Test
  void extratoUsaBrlEVintePorPaginaPorPadrao() throws Exception {
    when(consultas.extrato(null, 20, "BRL"))
        .thenReturn(new Views.Extrato(List.of(), new Dinheiro(0, "BRL"), null));

    mvc.perform(get("/api/v1/ledger/lancamentos").header("X-Papeis", "gestor-tenant"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.saldo.moeda").value("BRL"));
    verify(consultas).extrato(null, 20, "BRL");
  }

  @Test
  void parametroInvalidoDa400EmProblemDetails() throws Exception {
    when(consultas.extrato(any(), org.mockito.ArgumentMatchers.anyInt(), any()))
        .thenThrow(new RequisicaoInvalida("moeda inválida"));

    mvc.perform(
            get("/api/v1/ledger/lancamentos")
                .param("moeda", "real")
                .param("limite", "5")
                .header("X-Papeis", "gestor-tenant"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(ApiErrors.BASE + "requisicao-invalida"));
    verify(consultas).extrato(null, 5, "real");
  }
}
