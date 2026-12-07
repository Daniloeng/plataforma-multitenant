package br.dev.plataforma.catalogo;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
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
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracttesting.ProvedorHttp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Verifica o pact que o frontend gravou para o catálogo (pacts/frontend-catalogo-service.json):
 * cada interação é repetida contra os controllers de verdade, com o serviço dublê preparado pelo
 * estado do provedor (ADR-0019).
 */
@Provider("catalogo-service")
@Consumer("frontend")
@PactFolder("../../pacts")
class FrontendPactTest {

  static final Instant EM = Instant.parse("2026-11-26T09:00:00Z");
  static final String ARROZ = "prd-distribuidora-aurora-001";

  final ProdutoService service = mock(ProdutoService.class);

  static ProdutoView produto(String id, String sku, String nome, long centavos) {
    return new ProdutoView(id, sku, nome, new Dinheiro(centavos, "BRL"), true, EM, EM);
  }

  @BeforeEach
  void alvo(PactVerificationContext context) {
    Spring6MockMvcTestTarget alvo = new Spring6MockMvcTestTarget();
    alvo.setMockMvc(
        ProvedorHttp.mockMvc(
            List.of(new ProdutoController(service)), List.of(new ApiErrors()), List.of()));
    context.setTarget(alvo);
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaInteracao(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @State("o tenant distribuidora-aurora tem produtos no catálogo")
  void comProdutos() {
    when(service.listar(isNull(), any(), isNull(), anyInt()))
        .thenReturn(
            new ProdutoView.Pagina(
                List.of(produto(ARROZ, "ARZ-T1-5KG", "Arroz agulhinha tipo 1", 15990)),
                null,
                8,
                500,
                Plano.PROFISSIONAL,
                8));
  }

  @State("o produto prd-distribuidora-aurora-001 existe")
  void produtoExiste() {
    ProdutoView arroz = produto(ARROZ, "ARZ-T1-5KG", "Arroz agulhinha tipo 1", 15990);
    when(service.obter(eq(ARROZ), anyBoolean())).thenReturn(arroz);
    when(service.criar(any())).thenThrow(new CatalogoExceptions.SkuDuplicado("ARZ-T1-5KG"));
    when(service.alterarPreco(eq(ARROZ), any()))
        .thenAnswer(
            i ->
                produto(
                    ARROZ,
                    "ARZ-T1-5KG",
                    "Arroz agulhinha tipo 1",
                    i.<Dinheiro>getArgument(1).centavos()));
  }

  @State("o SKU CHA-MAT-250 não existe no tenant distribuidora-aurora")
  void skuLivre() {
    when(service.criar(any()))
        .thenAnswer(
            i -> {
              NovoProduto novo = i.getArgument(0);
              return produto("prd-novo", novo.sku(), novo.nome(), novo.preco().centavos());
            });
  }
}
