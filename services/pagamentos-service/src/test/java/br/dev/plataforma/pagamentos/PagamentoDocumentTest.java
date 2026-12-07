package br.dev.plataforma.pagamentos;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Máquina de estados do pagamento: sem status (marca) → APROVADO/RECUSADO → ESTORNADO. */
class PagamentoDocumentTest {

  private static final Instant CRIACAO = Instant.parse("2026-12-07T10:00:00Z");
  private static final Instant DEPOIS = Instant.parse("2026-12-07T10:05:00Z");

  @Test
  void documentoNovoAindaNaoFoiCobradoNemCancelado() {
    PagamentoDocument doc = PagamentoDocument.novo("pag-1");
    assertThat(doc.getId()).isEqualTo("pag-1");
    assertThat(doc.cobrado()).isFalse();
    assertThat(doc.isPedidoCancelado()).isFalse();
    assertThat(doc.getStatus()).isNull();
    assertThat(doc.getVersion()).isNull();
  }

  @Test
  void cobrancaAprovadaGuardaValorClienteEDatas() {
    PagamentoDocument doc = aprovado();

    assertThat(doc.cobrado()).isTrue();
    assertThat(doc.getStatus()).isEqualTo(StatusPagamento.APROVADO);
    assertThat(doc.getPedidoId()).isEqualTo("ped-1");
    assertThat(doc.getClienteId()).isEqualTo("cli-1");
    assertThat(doc.getValorCentavos()).isEqualTo(1_500L);
    assertThat(doc.getMoeda()).isEqualTo("BRL");
    assertThat(doc.getMotivoRecusa()).isNull();
    assertThat(doc.getCriadoEm()).isEqualTo(CRIACAO);
    assertThat(doc.getAtualizadoEm()).isEqualTo(CRIACAO);
  }

  @Test
  void cobrancaRecusadaGuardaOMotivo() {
    PagamentoDocument doc = PagamentoDocument.novo("pag-1");
    doc.cobrar(
        "ped-1", "cli-1", 9_000L, "BRL", new GatewayPagamento.Resultado(false, "limite"), CRIACAO);

    assertThat(doc.cobrado()).isTrue();
    assertThat(doc.getStatus()).isEqualTo(StatusPagamento.RECUSADO);
    assertThat(doc.getMotivoRecusa()).isEqualTo("limite");
  }

  @Test
  void cancelarPedidoAprovadoEstornaEAvisaQuePrecisaEstornar() {
    PagamentoDocument doc = aprovado();

    assertThat(doc.cancelarPedido(DEPOIS)).isTrue();
    assertThat(doc.getStatus()).isEqualTo(StatusPagamento.ESTORNADO);
    assertThat(doc.isPedidoCancelado()).isTrue();
    assertThat(doc.cobrado()).isTrue();
    assertThat(doc.getAtualizadoEm()).isEqualTo(DEPOIS);
    assertThat(doc.getCriadoEm()).isEqualTo(CRIACAO);
  }

  @Test
  void cancelarPedidoRecusadoSoMarcaSemEstorno() {
    PagamentoDocument doc = PagamentoDocument.novo("pag-1");
    doc.cobrar(
        "ped-1", "cli-1", 9_000L, "BRL", new GatewayPagamento.Resultado(false, "limite"), CRIACAO);

    assertThat(doc.cancelarPedido(DEPOIS)).isFalse();
    assertThat(doc.getStatus()).isEqualTo(StatusPagamento.RECUSADO);
    assertThat(doc.isPedidoCancelado()).isTrue();
    assertThat(doc.getAtualizadoEm()).isEqualTo(DEPOIS);
  }

  @Test
  void pagamentoJaEstornadoNaoEstornaDeNovo() {
    PagamentoDocument doc = aprovado();
    doc.cancelarPedido(DEPOIS);

    assertThat(doc.cancelarPedido(DEPOIS.plusSeconds(1))).isFalse();
    assertThat(doc.getStatus()).isEqualTo(StatusPagamento.ESTORNADO);
  }

  @Test
  void marcaDeCancelamentoNasceCanceladaESemCobranca() {
    PagamentoDocument marca = PagamentoDocument.marcaDeCancelamento("pag-2", "ped-2", CRIACAO);

    assertThat(marca.getId()).isEqualTo("pag-2");
    assertThat(marca.getPedidoId()).isEqualTo("ped-2");
    assertThat(marca.isPedidoCancelado()).isTrue();
    assertThat(marca.cobrado()).isFalse();
    assertThat(marca.getValorCentavos()).isNull();
    assertThat(marca.getCriadoEm()).isEqualTo(CRIACAO);
    assertThat(marca.getAtualizadoEm()).isEqualTo(CRIACAO);
  }

  @Test
  void tenantEhPreenchidoDeFora() {
    PagamentoDocument doc = PagamentoDocument.novo("pag-1");
    assertThat(doc.getTenantId()).isNull();
    doc.setTenantId("acme");
    assertThat(doc.getTenantId()).isEqualTo("acme");
  }

  private static PagamentoDocument aprovado() {
    PagamentoDocument doc = PagamentoDocument.novo("pag-1");
    doc.cobrar(
        "ped-1", "cli-1", 1_500L, "BRL", new GatewayPagamento.Resultado(true, null), CRIACAO);
    return doc;
  }
}
