package br.dev.plataforma.catalogo;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.spring.web.Caller;
import br.dev.plataforma.spring.web.CallerArgumentResolver;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Teste de componente da API: controller + validação + ApiErrors no Spring MVC, com o serviço
 * dublê. Confere papéis (X-Papeis), códigos HTTP e Problem Details. O filtro do X-Tenant-Id e o
 * banco ficam com o CatalogoServiceIT.
 */
class ProdutoControllerTest {

  static final Instant AGORA = Instant.parse("2026-12-07T10:00:00Z");
  static final ProdutoView CAFE =
      new ProdutoView("p1", "SKU-1", "Café", new Dinheiro(1990L, "BRL"), true, AGORA, AGORA);

  ProdutoService service;
  MockMvc mvc;

  @BeforeEach
  void preparar() {
    service = mock(ProdutoService.class);
    mvc =
        MockMvcBuilders.standaloneSetup(new ProdutoController(service))
            .setCustomArgumentResolvers(new CallerArgumentResolver())
            .setControllerAdvice(new ApiErrors())
            .build();
  }

  static MockHttpServletRequestBuilder como(MockHttpServletRequestBuilder req, String papeis) {
    return req.header(Caller.PAPEIS_HEADER, papeis).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void gestorCriaProdutoE201ComLocation() throws Exception {
    when(service.criar(any())).thenReturn(CAFE);

    mvc.perform(
            como(post("/api/v1/produtos"), Caller.GESTOR)
                .content("{\"sku\":\"SKU-1\",\"nome\":\"Café\",\"preco\":{\"centavos\":1990}}"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/v1/produtos/p1"))
        .andExpect(jsonPath("$.preco.moeda").value("BRL"));
    verify(service).criar(new NovoProduto("SKU-1", "Café", new Dinheiro(1990L, "BRL")));
  }

  @Test
  void compradorNaoEscreveERecebe403AcessoNegado() throws Exception {
    mvc.perform(
            como(post("/api/v1/produtos"), Caller.COMPRADOR)
                .content("{\"sku\":\"SKU-1\",\"nome\":\"Café\",\"preco\":{\"centavos\":1}}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.type").value("https://plataforma.dev.br/problemas/acesso-negado"));
    mvc.perform(como(patch("/api/v1/produtos/p1"), Caller.COMPRADOR).content("{\"ativo\":false}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            como(put("/api/v1/produtos/p1/preco"), Caller.COMPRADOR).content("{\"centavos\":1}"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(service);
  }

  @Test
  void corpoInvalidoE400ListandoCampoEMotivoEmOrdem() throws Exception {
    mvc.perform(
            como(post("/api/v1/produtos"), Caller.ADMIN)
                .content("{\"sku\":\"x\",\"nome\":\"Café\",\"preco\":{\"centavos\":-1}}"))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.type").value("https://plataforma.dev.br/problemas/requisicao-invalida"))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("preco.centavos: ")))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("; sku: ")));
    verifyNoInteractions(service);
  }

  @Test
  void jsonIlegivelE400ComDicaDoFormato() throws Exception {
    mvc.perform(como(put("/api/v1/produtos/p1/preco"), Caller.GESTOR).content("{\"centavos\":1.5x"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.title").value("Requisição inválida"))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("centavos")));
  }

  @Test
  void gestorAlteraProdutoEPreco() throws Exception {
    when(service.alterar(eq("p1"), any())).thenReturn(CAFE);
    when(service.alterarPreco(eq("p1"), any())).thenReturn(CAFE);

    mvc.perform(como(patch("/api/v1/produtos/p1"), Caller.GESTOR).content("{\"ativo\":false}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("p1"));
    verify(service).alterar("p1", new AlteracaoProduto(null, false));

    mvc.perform(
            como(put("/api/v1/produtos/p1/preco"), Caller.GESTOR)
                .content("{\"centavos\":2490,\"moeda\":\"USD\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.preco.centavos").value(1990));
    verify(service).alterarPreco("p1", new Dinheiro(2490L, "USD"));
  }

  @Test
  void compradorSoEnxergaAtivosMesmoPedindoInativos() throws Exception {
    when(service.listar(any(), any(), any(), eq(20)))
        .thenReturn(new ProdutoView.Pagina(List.of(CAFE), null, 1, 20, Plano.GRATUITO, 1));

    mvc.perform(como(get("/api/v1/produtos?ativo=false&busca=caf"), Caller.COMPRADOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.itens[0].sku").value("SKU-1"));
    verify(service).listar("caf", Boolean.TRUE, null, 20);

    mvc.perform(como(get("/api/v1/produtos/p1"), Caller.COMPRADOR)).andExpect(status().isOk());
    verify(service).obter("p1", false);
  }

  @Test
  void gestorEscolheOFiltroDeSituacaoEVeInativos() throws Exception {
    when(service.listar(any(), any(), any(), eq(5)))
        .thenReturn(new ProdutoView.Pagina(List.of(), null, 0, 20, Plano.GRATUITO, 0));
    when(service.obter("p1", true)).thenReturn(CAFE);

    mvc.perform(como(get("/api/v1/produtos?ativo=false&limite=5&cursor=abc"), Caller.GESTOR))
        .andExpect(status().isOk());
    verify(service).listar(null, Boolean.FALSE, "abc", 5);

    mvc.perform(como(get("/api/v1/produtos"), Caller.ADMIN + "," + Caller.COMPRADOR))
        .andExpect(status().isOk());

    mvc.perform(como(get("/api/v1/produtos/p1"), Caller.ADMIN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.nome").value("Café"));
  }

  @Test
  void produtoInexistenteE404EmProblemDetails() throws Exception {
    when(service.obter("p9", true)).thenThrow(new CatalogoExceptions.NaoEncontrado("p9"));

    mvc.perform(como(get("/api/v1/produtos/p9"), Caller.GESTOR))
        .andExpect(status().isNotFound())
        .andExpect(header().string("Content-Type", "application/problem+json"))
        .andExpect(jsonPath("$.status").value(404));
  }
}
