package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Cópia local do produto (R05): cada metade só aceita versão mais nova que a guardada. */
class ProdutoLocalTest {

  @Test
  void chaveDoDocumentoPrefixaOTenant() {
    ProdutoLocal p = new ProdutoLocal("acme", "p1");
    assertThat(ProdutoLocal.chave("acme", "p1")).isEqualTo("acme:p1");
    assertThat(p.getId()).isEqualTo("acme:p1");
    assertThat(p.getTenantId()).isEqualTo("acme");
    assertThat(p.getProdutoId()).isEqualTo("p1");
    assertThat(p.getVersaoProduto()).isEqualTo(ProdutoLocal.NENHUMA);
    assertThat(p.getVersaoPreco()).isEqualTo(ProdutoLocal.NENHUMA);
    p.setTenantId("globex");
    assertThat(p.getTenantId()).isEqualTo("globex");
  }

  @Test
  void produtoAlteradoComVersaoMaiorSubstituiSkuNomeEAtivo() {
    ProdutoLocal p = new ProdutoLocal("acme", "p1");
    assertThat(p.aplicarProduto("SKU-1", "Caneta", true, 0)).isTrue();
    assertThat(p.aplicarProduto("SKU-2", "Caneta azul", false, 5)).isTrue();
    assertThat(p.getSku()).isEqualTo("SKU-2");
    assertThat(p.getNome()).isEqualTo("Caneta azul");
    assertThat(p.isAtivo()).isFalse();
    assertThat(p.getVersaoProduto()).isEqualTo(5);
  }

  @Test
  void produtoAlteradoComVersaoMenorOuIgualEIgnorado() {
    ProdutoLocal p = new ProdutoLocal("acme", "p1");
    p.aplicarProduto("SKU-1", "Caneta", true, 5);
    assertThat(p.aplicarProduto("SKU-X", "Velho", false, 5)).isFalse();
    assertThat(p.aplicarProduto("SKU-X", "Velho", false, 4)).isFalse();
    assertThat(p.getSku()).isEqualTo("SKU-1");
    assertThat(p.getNome()).isEqualTo("Caneta");
    assertThat(p.isAtivo()).isTrue();
    assertThat(p.getVersaoProduto()).isEqualTo(5);
  }

  @Test
  void precoAlteradoComVersaoMaiorSubstituiPrecoEMoedaMasNaoOSkuJaConhecido() {
    ProdutoLocal p = new ProdutoLocal("acme", "p1");
    p.aplicarProduto("SKU-1", "Caneta", true, 0);
    assertThat(p.aplicarPreco("SKU-OUTRO", 990, "BRL", 0)).isTrue();
    assertThat(p.aplicarPreco("SKU-OUTRO", 1_090, "USD", 1)).isTrue();
    assertThat(p.getPrecoCentavos()).isEqualTo(1_090);
    assertThat(p.getMoeda()).isEqualTo("USD");
    assertThat(p.getVersaoPreco()).isEqualTo(1);
    assertThat(p.getSku()).isEqualTo("SKU-1");
  }

  @Test
  void precoAlteradoComVersaoMenorOuIgualEIgnorado() {
    ProdutoLocal p = new ProdutoLocal("acme", "p1");
    p.aplicarPreco("SKU-1", 990, "BRL", 3);
    assertThat(p.aplicarPreco("SKU-1", 1, "USD", 3)).isFalse();
    assertThat(p.aplicarPreco("SKU-1", 1, "USD", 2)).isFalse();
    assertThat(p.getPrecoCentavos()).isEqualTo(990);
    assertThat(p.getMoeda()).isEqualTo("BRL");
    assertThat(p.getVersaoPreco()).isEqualTo(3);
  }

  @Test
  void primeiroEventoDeVersaoZeroEAceito() {
    ProdutoLocal p = new ProdutoLocal("acme", "p1");
    assertThat(p.aplicarProduto("SKU-1", "Caneta", true, 0)).isTrue();
    assertThat(p.aplicarPreco("SKU-1", 10, "BRL", 0)).isTrue();
    assertThat(p.disponivel()).isTrue();
  }

  @Test
  void soFicaDisponivelAtivoComProdutoEPrecoConhecidos() {
    ProdutoLocal soProduto = new ProdutoLocal("acme", "p1");
    soProduto.aplicarProduto("SKU-1", "Caneta", true, 0);
    assertThat(soProduto.disponivel()).isFalse();

    ProdutoLocal inativo = new ProdutoLocal("acme", "p2");
    inativo.aplicarProduto("SKU-2", "Lápis", false, 0);
    inativo.aplicarPreco("SKU-2", 10, "BRL", 0);
    assertThat(inativo.disponivel()).isFalse();

    // Ativo sem produto.alterado não acontece pelo construtor, mas a versão também é exigida.
    ProdutoLocal soPreco = new ProdutoLocal("acme", "p3");
    soPreco.aplicarPreco("SKU-3", 10, "BRL", 0);
    org.springframework.test.util.ReflectionTestUtils.setField(soPreco, "ativo", true);
    assertThat(soPreco.disponivel()).isFalse();
  }
}
