package br.dev.plataforma.catalogo;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Regras de mudança do produto: só muda (e só gera evento) o que mudou de fato. */
class ProdutoDocumentTest {

  static final Instant CRIADO = Instant.parse("2026-12-01T00:00:00Z");
  static final Instant DEPOIS = Instant.parse("2026-12-02T00:00:00Z");

  ProdutoDocument novo() {
    return new ProdutoDocument("p1", "SKU-1", "Café", 1990, "BRL", CRIADO);
  }

  @Test
  void produtoNovoNasceAtivoSemTenantESemVersao() {
    ProdutoDocument p = novo();
    assertThat(p.getId()).isEqualTo("p1");
    assertThat(p.getSku()).isEqualTo("SKU-1");
    assertThat(p.getNome()).isEqualTo("Café");
    assertThat(p.getPrecoCentavos()).isEqualTo(1990);
    assertThat(p.getMoeda()).isEqualTo("BRL");
    assertThat(p.isAtivo()).isTrue();
    assertThat(p.getCriadoEm()).isEqualTo(CRIADO);
    assertThat(p.getAtualizadoEm()).isEqualTo(CRIADO);
    assertThat(p.getVersion()).isNull();
    assertThat(p.getTenantId()).as("preenchido pelo TenantOwned na gravação").isNull();
    p.setTenantId("loja-a");
    assertThat(p.getTenantId()).isEqualTo("loja-a");
  }

  @Test
  void alterarNomeDiferenteMudaEAtualizaData() {
    ProdutoDocument p = novo();
    assertThat(p.alterar("Chá", null, DEPOIS)).isTrue();
    assertThat(p.getNome()).isEqualTo("Chá");
    assertThat(p.isAtivo()).isTrue();
    assertThat(p.getAtualizadoEm()).isEqualTo(DEPOIS);
    assertThat(p.getCriadoEm()).isEqualTo(CRIADO);
  }

  @Test
  void alterarSoSituacaoMudaEAtualizaData() {
    ProdutoDocument p = novo();
    assertThat(p.alterar(null, false, DEPOIS)).isTrue();
    assertThat(p.isAtivo()).isFalse();
    assertThat(p.getNome()).isEqualTo("Café");
    assertThat(p.getAtualizadoEm()).isEqualTo(DEPOIS);
    assertThat(p.alterar(null, true, DEPOIS.plusSeconds(1))).isTrue();
    assertThat(p.isAtivo()).isTrue();
  }

  @Test
  void alterarComOsMesmosValoresNaoMudaNemAtualizaData() {
    ProdutoDocument p = novo();
    assertThat(p.alterar("Café", true, DEPOIS)).isFalse();
    assertThat(p.alterar(null, null, DEPOIS)).isFalse();
    assertThat(p.getAtualizadoEm()).isEqualTo(CRIADO);
  }

  @Test
  void alterarNomeESituacaoJuntosDevolveTrue() {
    ProdutoDocument p = novo();
    assertThat(p.alterar("Chá", false, DEPOIS)).isTrue();
    assertThat(p.getNome()).isEqualTo("Chá");
    assertThat(p.isAtivo()).isFalse();
  }

  @Test
  void mesmoNomeComSituacaoNovaAindaMuda() {
    ProdutoDocument p = novo();
    assertThat(p.alterar("Café", false, DEPOIS)).isTrue();
    assertThat(p.getAtualizadoEm()).isEqualTo(DEPOIS);
  }

  @Test
  void alterarPrecoSoMudaSeCentavosOuMoedaMudarem() {
    ProdutoDocument p = novo();
    assertThat(p.alterarPreco(1990, "BRL", DEPOIS)).isFalse();
    assertThat(p.getAtualizadoEm()).isEqualTo(CRIADO);

    assertThat(p.alterarPreco(1990, "USD", DEPOIS)).as("só a moeda").isTrue();
    assertThat(p.getMoeda()).isEqualTo("USD");
    assertThat(p.getAtualizadoEm()).isEqualTo(DEPOIS);

    Instant maisTarde = DEPOIS.plusSeconds(60);
    assertThat(p.alterarPreco(2490, "USD", maisTarde)).as("só os centavos").isTrue();
    assertThat(p.getPrecoCentavos()).isEqualTo(2490);
    assertThat(p.getAtualizadoEm()).isEqualTo(maisTarde);
  }
}
