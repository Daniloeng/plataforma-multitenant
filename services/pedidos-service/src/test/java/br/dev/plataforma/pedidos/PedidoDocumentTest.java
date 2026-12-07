package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class PedidoDocumentTest {

  private static final Instant CRIADO = Instant.parse("2026-11-20T10:00:00Z");
  private static final Instant MUDOU = Instant.parse("2026-11-20T10:05:00Z");

  /** Pedido gravado antes do Dia 8: sem o campo historico. */
  private static PedidoDocument legado(StatusPedido status, MotivoCancelamento motivo) {
    PedidoDocument doc = new PedidoDocument();
    ReflectionTestUtils.setField(doc, "status", status);
    ReflectionTestUtils.setField(doc, "criadoEm", CRIADO);
    ReflectionTestUtils.setField(doc, "atualizadoEm", MUDOU);
    ReflectionTestUtils.setField(doc, "pagamentoId", "pag-1");
    ReflectionTestUtils.setField(doc, "motivoCancelamento", motivo);
    return doc;
  }

  @Test
  void pedidoLegadoGanhaHistoricoDerivadoDoStatus() {
    assertThat(legado(StatusPedido.PENDENTE, null).marcos())
        .containsExactly(new PedidoDocument.Marco(TipoMarco.CRIADO, CRIADO, null));
    assertThat(legado(StatusPedido.CONFIRMADO, null).marcos())
        .extracting(PedidoDocument.Marco::tipo)
        .containsExactly(TipoMarco.CRIADO, TipoMarco.PAGO);
    PedidoDocument expirado = legado(StatusPedido.CANCELADO, MotivoCancelamento.EXPIRADO);
    ReflectionTestUtils.setField(expirado, "pagamentoId", null);
    assertThat(expirado.marcos().get(1))
        .isEqualTo(new PedidoDocument.Marco(TipoMarco.CANCELADO, MUDOU, "EXPIRADO"));
    // Pago e cancelado antes do Dia 8: já foi estornado.
    assertThat(legado(StatusPedido.CANCELADO, MotivoCancelamento.SOLICITADO_PELO_CLIENTE).marcos())
        .extracting(PedidoDocument.Marco::tipo)
        .containsExactly(
            TipoMarco.CRIADO, TipoMarco.PAGO, TipoMarco.CANCELADO, TipoMarco.ESTORNADO);
    assertThat(legado(StatusPedido.CANCELADO, MotivoCancelamento.PAGAMENTO_RECUSADO).marcos())
        .extracting(PedidoDocument.Marco::tipo)
        .containsExactly(TipoMarco.CRIADO, TipoMarco.RECUSADO, TipoMarco.CANCELADO);
  }

  @Test
  void estornoEntraUmaVezSo() {
    PedidoDocument doc =
        new PedidoDocument("p1", "cli", "chave-123", "h", List.of(), 100, "BRL", CRIADO);
    doc.confirmar("pag-1", MUDOU);
    doc.cancelar(MotivoCancelamento.SOLICITADO_PELO_CLIENTE, MUDOU);
    assertThat(doc.estornar("pag-1", MUDOU)).isTrue();
    assertThat(doc.estornar("pag-1", MUDOU)).isFalse();
    assertThat(doc.marcos())
        .extracting(PedidoDocument.Marco::tipo)
        .containsExactly(
            TipoMarco.CRIADO, TipoMarco.PAGO, TipoMarco.CANCELADO, TipoMarco.ESTORNADO);
  }

  private static PedidoDocument novo() {
    return new PedidoDocument(
        "p1",
        "cli",
        "chave-123",
        "h",
        List.of(new PedidoDocument.Item("prod", "SKU", "Nome", 2, 150)),
        300,
        "BRL",
        CRIADO);
  }

  @Test
  void pedidoNovoNascePendenteComMarcoCriadoEDadosDaCriacao() {
    PedidoDocument doc = novo();
    assertThat(doc.getStatus()).isEqualTo(StatusPedido.PENDENTE);
    assertThat(doc.getId()).isEqualTo("p1");
    assertThat(doc.getClienteId()).isEqualTo("cli");
    assertThat(doc.getIdempotencyKey()).isEqualTo("chave-123");
    assertThat(doc.getRequestHash()).isEqualTo("h");
    assertThat(doc.getTotalCentavos()).isEqualTo(300);
    assertThat(doc.getMoeda()).isEqualTo("BRL");
    assertThat(doc.getCriadoEm()).isEqualTo(CRIADO);
    assertThat(doc.getAtualizadoEm()).isEqualTo(CRIADO);
    assertThat(doc.getPagamentoId()).isNull();
    assertThat(doc.getMotivoCancelamento()).isNull();
    assertThat(doc.getVersion()).isNull();
    assertThat(doc.getItens())
        .containsExactly(new PedidoDocument.Item("prod", "SKU", "Nome", 2, 150));
    assertThat(doc.marcos())
        .containsExactly(new PedidoDocument.Marco(TipoMarco.CRIADO, CRIADO, null));
    doc.setTenantId("acme");
    assertThat(doc.getTenantId()).isEqualTo("acme");
  }

  @Test
  void confirmarViraConfirmadoGuardaOPagamentoEAnotaPago() {
    PedidoDocument doc = novo();
    doc.confirmar("pag-1", MUDOU);
    assertThat(doc.getStatus()).isEqualTo(StatusPedido.CONFIRMADO);
    assertThat(doc.getPagamentoId()).isEqualTo("pag-1");
    assertThat(doc.getAtualizadoEm()).isEqualTo(MUDOU);
    assertThat(doc.getCriadoEm()).isEqualTo(CRIADO);
    assertThat(doc.marcos())
        .containsExactly(
            new PedidoDocument.Marco(TipoMarco.CRIADO, CRIADO, null),
            new PedidoDocument.Marco(TipoMarco.PAGO, MUDOU, "pag-1"));
  }

  @Test
  void recusarSoAnotaOMotivoSemMudarOStatus() {
    PedidoDocument doc = novo();
    doc.recusar("saldo insuficiente", MUDOU);
    assertThat(doc.getStatus()).isEqualTo(StatusPedido.PENDENTE);
    assertThat(doc.getAtualizadoEm()).isEqualTo(CRIADO);
    assertThat(doc.marcos().getLast())
        .isEqualTo(new PedidoDocument.Marco(TipoMarco.RECUSADO, MUDOU, "saldo insuficiente"));
  }

  @Test
  void cancelarGuardaOMotivoEAnotaCanceladoComONomeDoMotivo() {
    PedidoDocument doc = novo();
    doc.cancelar(MotivoCancelamento.EXPIRADO, MUDOU);
    assertThat(doc.getStatus()).isEqualTo(StatusPedido.CANCELADO);
    assertThat(doc.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.EXPIRADO);
    assertThat(doc.getAtualizadoEm()).isEqualTo(MUDOU);
    assertThat(doc.marcos().getLast())
        .isEqualTo(new PedidoDocument.Marco(TipoMarco.CANCELADO, MUDOU, "EXPIRADO"));
  }

  @Test
  void estornoGuardaOPagamentoEAtualizaOMomento() {
    PedidoDocument doc = novo();
    Instant depois = MUDOU.plusSeconds(60);
    assertThat(doc.estornar("pag-9", depois)).isTrue();
    assertThat(doc.getAtualizadoEm()).isEqualTo(depois);
    assertThat(doc.marcos().getLast())
        .isEqualTo(new PedidoDocument.Marco(TipoMarco.ESTORNADO, depois, "pag-9"));
  }

  @Test
  void marcosDevolvidosNaoAlteramOPedido() {
    PedidoDocument doc = novo();
    assertThatThrownBy(() -> doc.marcos().add(new PedidoDocument.Marco(TipoMarco.PAGO, MUDOU, "x")))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThat(legado(StatusPedido.PENDENTE, null).marcos()).isUnmodifiable();
    assertThat(doc.marcos()).hasSize(1);
  }

  @Test
  void pedidoLegadoConfirmadoTemPagoNaDataDaUltimaMudancaComOPagamento() {
    assertThat(legado(StatusPedido.CONFIRMADO, null).marcos())
        .containsExactly(
            new PedidoDocument.Marco(TipoMarco.CRIADO, CRIADO, null),
            new PedidoDocument.Marco(TipoMarco.PAGO, MUDOU, "pag-1"));
  }

  @Test
  void pedidoLegadoRecusadoTemRecusaSemDetalheECancelamento() {
    assertThat(legado(StatusPedido.CANCELADO, MotivoCancelamento.PAGAMENTO_RECUSADO).marcos())
        .containsExactly(
            new PedidoDocument.Marco(TipoMarco.CRIADO, CRIADO, null),
            new PedidoDocument.Marco(TipoMarco.RECUSADO, MUDOU, null),
            new PedidoDocument.Marco(TipoMarco.CANCELADO, MUDOU, "PAGAMENTO_RECUSADO"));
  }

  @Test
  void pedidoLegadoPagoECanceladoTemPagoCanceladoEEstornoComOPagamento() {
    assertThat(legado(StatusPedido.CANCELADO, MotivoCancelamento.CANCELADO_PELO_TENANT).marcos())
        .containsExactly(
            new PedidoDocument.Marco(TipoMarco.CRIADO, CRIADO, null),
            new PedidoDocument.Marco(TipoMarco.PAGO, MUDOU, "pag-1"),
            new PedidoDocument.Marco(TipoMarco.CANCELADO, MUDOU, "CANCELADO_PELO_TENANT"),
            new PedidoDocument.Marco(TipoMarco.ESTORNADO, MUDOU, "pag-1"));
  }

  @Test
  void pedidoLegadoCanceladoSemMotivoFicaSoComACriacao() {
    assertThat(legado(StatusPedido.CANCELADO, null).marcos())
        .containsExactly(new PedidoDocument.Marco(TipoMarco.CRIADO, CRIADO, null));
  }

  @Test
  void estornoDePedidoLegadoJaEstornadoNaoEntraDeNovo() {
    PedidoDocument doc = legado(StatusPedido.CANCELADO, MotivoCancelamento.SOLICITADO_PELO_CLIENTE);
    assertThat(doc.estornar("pag-1", MUDOU.plusSeconds(1))).isFalse();
    assertThat(doc.getAtualizadoEm()).isEqualTo(MUDOU);
  }
}
