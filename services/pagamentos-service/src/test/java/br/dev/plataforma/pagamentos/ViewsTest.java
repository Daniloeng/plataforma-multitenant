package br.dev.plataforma.pagamentos;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Representações públicas: cada campo do documento vai para o campo certo do contrato. */
class ViewsTest {

  private static final Instant QUANDO = Instant.parse("2026-12-07T10:00:00Z");

  @Test
  void pagamentoViewCopiaOsCamposEJuntaValorEMoedaEmDinheiro() {
    PagamentoDocument doc = PagamentoDocument.novo("pag-1");
    doc.cobrar(
        "ped-1", "cli-1", 9_000L, "USD", new GatewayPagamento.Resultado(false, "limite"), QUANDO);
    doc.cancelarPedido(QUANDO.plusSeconds(60));

    Views.PagamentoView view = Views.PagamentoView.of(doc);

    assertThat(view)
        .isEqualTo(
            new Views.PagamentoView(
                "pag-1",
                "ped-1",
                "cli-1",
                StatusPagamento.RECUSADO,
                new Dinheiro(9_000L, "USD"),
                "limite",
                QUANDO,
                QUANDO.plusSeconds(60)));
  }

  @Test
  void lancamentoViewCopiaOsCamposDaPartida() {
    Lancamento l =
        new Lancamento(
            "lan-1",
            "pag-1",
            "ped-1",
            Lancamento.Conta.RECEITA_TENANT,
            Lancamento.Natureza.CREDITO,
            1_500L,
            "BRL",
            QUANDO);
    l.setTenantId("acme");

    assertThat(Views.LancamentoView.of(l))
        .isEqualTo(
            new Views.LancamentoView(
                "lan-1",
                "pag-1",
                "ped-1",
                Lancamento.Conta.RECEITA_TENANT,
                Lancamento.Natureza.CREDITO,
                new Dinheiro(1_500L, "BRL"),
                QUANDO));
    assertThat(l.getTenantId()).isEqualTo("acme");
  }
}
