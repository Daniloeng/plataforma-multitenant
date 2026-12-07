package br.dev.plataforma.catalogo;

import static org.assertj.core.api.Assertions.assertThat;

import br.dev.plataforma.contracts.tenants.Plano;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Corpos da API (validação do contrato), cópia local do tenant e limites por plano. */
class ValoresDoCatalogoTest {

  static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

  static Set<String> camposInvalidos(Object corpo) {
    return VALIDATOR.validate(corpo).stream()
        .map(ConstraintViolation::getPropertyPath)
        .map(Object::toString)
        .collect(Collectors.toSet());
  }

  @Test
  void dinheiroSemMoedaVaiParaBrlEComMoedaMantem() {
    assertThat(new Dinheiro(100L, null).moeda()).isEqualTo("BRL");
    assertThat(new Dinheiro(100L, "USD").moeda()).isEqualTo("USD");
  }

  @Test
  void dinheiroExigeCentavosNaoNegativosEMoedaIso() {
    assertThat(camposInvalidos(new Dinheiro(0L, "BRL"))).isEmpty();
    assertThat(camposInvalidos(new Dinheiro(-1L, "BRL"))).containsExactly("centavos");
    assertThat(camposInvalidos(new Dinheiro(null, "BRL"))).containsExactly("centavos");
    assertThat(camposInvalidos(new Dinheiro(1L, "brl"))).containsExactly("moeda");
    assertThat(camposInvalidos(new Dinheiro(1L, "REAL"))).containsExactly("moeda");
  }

  @ParameterizedTest
  @ValueSource(strings = {"ABC", "SKU-1", "A1-B2-C3", "ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"})
  void skuValido(String sku) {
    assertThat(camposInvalidos(new NovoProduto(sku, "Café", new Dinheiro(1L, null)))).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"AB", "sku-1", "SKU 1", "SKU_1", "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456"})
  void skuInvalido(String sku) {
    assertThat(camposInvalidos(new NovoProduto(sku, "Café", new Dinheiro(1L, null))))
        .containsExactly("sku");
  }

  @Test
  void novoProdutoExigeSkuNomeEPrecoValidos() {
    assertThat(camposInvalidos(new NovoProduto(null, " ", null)))
        .containsExactlyInAnyOrder("sku", "nome", "preco");
    assertThat(camposInvalidos(new NovoProduto("SKU-1", "x".repeat(201), new Dinheiro(1L, null))))
        .containsExactly("nome");
    assertThat(camposInvalidos(new NovoProduto("SKU-1", "Café", new Dinheiro(-5L, null))))
        .as("preço validado em cascata")
        .containsExactly("preco.centavos");
  }

  @Test
  void alteracaoSoEVaziaSemNomeESemSituacao() {
    assertThat(new AlteracaoProduto(null, null).vazia()).isTrue();
    assertThat(new AlteracaoProduto("Chá", null).vazia()).isFalse();
    assertThat(new AlteracaoProduto(null, false).vazia()).isFalse();
    assertThat(camposInvalidos(new AlteracaoProduto("x", null))).containsExactly("nome");
  }

  @Test
  void copiaLocalDoTenantUsaOTenantComoId() {
    TenantPlano t = new TenantPlano("loja-a", Plano.PROFISSIONAL, false, 7);
    assertThat(t.getId()).isEqualTo("loja-a");
    assertThat(t.getTenantId()).isEqualTo("loja-a");
    assertThat(t.getPlano()).isEqualTo(Plano.PROFISSIONAL);
    assertThat(t.isAtivo()).isFalse();
    assertThat(t.getVersao()).isEqualTo(7);
    t.setTenantId("loja-b");
    assertThat(t.getTenantId()).isEqualTo("loja-b");
  }

  @Test
  void limitesPadraoPorPlanoESobrescritaParcial() {
    CatalogoProperties padrao = new CatalogoProperties(null);
    assertThat(padrao.limiteDe(Plano.GRATUITO)).isEqualTo(20);
    assertThat(padrao.limiteDe(Plano.PROFISSIONAL)).isEqualTo(500);
    assertThat(padrao.limiteDe(Plano.EMPRESARIAL)).isEqualTo(10_000);
    CatalogoProperties ajustado = new CatalogoProperties(Map.of(Plano.GRATUITO, 2));
    assertThat(ajustado.limiteDe(Plano.GRATUITO)).isEqualTo(2);
    assertThat(ajustado.limiteDe(Plano.PROFISSIONAL)).isEqualTo(500);
  }

  @Test
  void viewCopiaOsCamposDoDocumento() {
    Instant criado = Instant.parse("2026-12-01T00:00:00Z");
    ProdutoDocument doc = new ProdutoDocument("p1", "SKU-1", "Café", 1990, "USD", criado);
    doc.alterar(null, false, criado.plusSeconds(5));
    assertThat(ProdutoView.of(doc))
        .isEqualTo(
            new ProdutoView(
                "p1",
                "SKU-1",
                "Café",
                new Dinheiro(1990L, "USD"),
                false,
                criado,
                criado.plusSeconds(5)));
  }
}
