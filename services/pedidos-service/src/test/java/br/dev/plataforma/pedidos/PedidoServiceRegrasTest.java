package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.dev.plataforma.contracts.pedidos.ItemPedido;
import br.dev.plataforma.contracts.pedidos.PedidoCancelado;
import br.dev.plataforma.contracts.pedidos.PedidoConfirmado;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.outbox.Outbox;
import br.dev.plataforma.spring.tenancy.MissingTenantException;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Regras do {@link PedidoService} com o MongoDB e o outbox simulados: o que é gravado e o que é
 * publicado. As consultas de verdade (filtro por tenant, índices) ficam com o {@code
 * PedidosServiceIT}.
 */
class PedidoServiceRegrasTest {

  private static final TenantId ACME = TenantId.of("acme");

  /** Relógio com nanossegundos: o serviço trunca para milissegundos (precisão do BSON). */
  private static final Instant AGORA = Instant.parse("2026-12-01T10:00:00.123456789Z");

  private static final Instant AGORA_MS = Instant.parse("2026-12-01T10:00:00.123Z");

  private final MongoOperations mongo = mock(MongoOperations.class);
  private final Outbox outbox = mock(Outbox.class);
  private final PedidoService service =
      new PedidoService(mongo, outbox, Clock.fixed(AGORA, ZoneOffset.UTC));

  /** Eventos que o serviço mandou ao outbox, com o agregado de cada um. */
  private final List<SpecificRecord> eventos = new ArrayList<>();

  private final List<String> agregados = new ArrayList<>();

  @BeforeEach
  void simulaGravacoes() {
    // O MongoDB carimba o tenant (callback da plataforma) e a versão (@Version) ao gravar.
    when(mongo.insert(any(PedidoDocument.class)))
        .thenAnswer(
            inv -> {
              PedidoDocument doc = inv.getArgument(0);
              doc.setTenantId("acme");
              ReflectionTestUtils.setField(doc, "version", 0L);
              return doc;
            });
    when(mongo.save(any(PedidoDocument.class)))
        .thenAnswer(
            inv -> {
              PedidoDocument doc = inv.getArgument(0);
              Long v = doc.getVersion();
              ReflectionTestUtils.setField(doc, "version", v == null ? 0L : v + 1);
              return doc;
            });
    when(outbox.append(any(SpecificRecord.class), anyString()))
        .thenAnswer(
            inv -> {
              eventos.add(inv.getArgument(0));
              agregados.add(inv.getArgument(1));
              return null;
            });
  }

  private static <T> T comoAcme(Supplier<T> acao) {
    return TenantContext.callAsUnchecked(ACME, acao);
  }

  private static ProdutoLocal produto(String id, long centavos, String moeda, boolean ativo) {
    ProdutoLocal p = new ProdutoLocal("acme", id);
    p.aplicarProduto("SKU-" + id, "Produto " + id, ativo, 1);
    p.aplicarPreco("SKU-" + id, centavos, moeda, 1);
    return p;
  }

  private void catalogo(ProdutoLocal... produtos) {
    when(mongo.find(any(Query.class), eq(ProdutoLocal.class))).thenReturn(List.of(produtos));
  }

  private static NovoPedido pedidoDe(Object... produtoQuantidade) {
    List<NovoPedido.Item> itens = new ArrayList<>();
    for (int i = 0; i < produtoQuantidade.length; i += 2) {
      itens.add(
          new NovoPedido.Item((String) produtoQuantidade[i], (Integer) produtoQuantidade[i + 1]));
    }
    return new NovoPedido(itens);
  }

  private static PedidoDocument gravado(String id, String clienteId, StatusPedido status) {
    PedidoDocument doc =
        new PedidoDocument(
            id,
            clienteId,
            "chave-0001",
            "hash",
            List.of(new PedidoDocument.Item("p1", "SKU-p1", "Produto p1", 1, 500)),
            500,
            "BRL",
            Instant.parse("2026-12-01T09:00:00Z"));
    doc.setTenantId("acme");
    ReflectionTestUtils.setField(doc, "version", 3L);
    if (status == StatusPedido.CONFIRMADO) {
      doc.confirmar("pag-1", Instant.parse("2026-12-01T09:01:00Z"));
    } else if (status == StatusPedido.CANCELADO) {
      doc.cancelar(MotivoCancelamento.EXPIRADO, Instant.parse("2026-12-01T09:20:00Z"));
    }
    return doc;
  }

  private void pedidoNoBanco(PedidoDocument doc) {
    when(mongo.findOne(any(Query.class), eq(PedidoDocument.class))).thenReturn(doc);
  }

  // ---------------------------------------------------------------- criação

  @Test
  void criarUsaPrecoNomeESkuDaCopiaLocalESomaOTotal() {
    catalogo(produto("p1", 1_250, "BRL", true), produto("p2", 300, "BRL", true));

    PedidoView.Criacao criacao =
        comoAcme(() -> service.criar("cli-1", "chave-0001", pedidoDe("p1", 2, "p2", 5)));

    assertThat(criacao.repetido()).isFalse();
    PedidoView view = criacao.pedido();
    assertThat(view.status()).isEqualTo(StatusPedido.PENDENTE);
    assertThat(view.clienteId()).isEqualTo("cli-1");
    assertThat(view.total()).isEqualTo(new Dinheiro(2 * 1_250 + 5 * 300, "BRL"));
    assertThat(view.itens())
        .containsExactly(
            new PedidoView.ItemView("p1", "SKU-p1", "Produto p1", 2, new Dinheiro(1_250, "BRL")),
            new PedidoView.ItemView("p2", "SKU-p2", "Produto p2", 5, new Dinheiro(300, "BRL")));
    assertThat(view.criadoEm()).isEqualTo(AGORA_MS);
    assertThat(view.atualizadoEm()).isEqualTo(AGORA_MS);

    ArgumentCaptor<PedidoDocument> inserido = ArgumentCaptor.forClass(PedidoDocument.class);
    verify(mongo).insert(inserido.capture());
    assertThat(inserido.getValue().getIdempotencyKey()).isEqualTo("chave-0001");
    assertThat(inserido.getValue().getRequestHash())
        .isEqualTo(PedidoService.hash(pedidoDe("p1", 2, "p2", 5)));
    assertThat(inserido.getValue().getId()).isNotBlank().isEqualTo(view.id());
  }

  @Test
  void criarPublicaPedidoCriadoComChaveDoAgregadoEItensComPreco() {
    catalogo(produto("p1", 1_250, "BRL", true));

    PedidoView view =
        comoAcme(() -> service.criar("cli-1", "chave-0001", pedidoDe("p1", 2))).pedido();

    assertThat(eventos).hasSize(1);
    assertThat(agregados).containsExactly(view.id());
    PedidoCriado criado = (PedidoCriado) eventos.getFirst();
    assertThat(criado.getEventId()).isNotNull();
    assertThat(criado.getTenantId()).isEqualTo("acme");
    assertThat(criado.getOccurredAt()).isEqualTo(AGORA_MS);
    assertThat(criado.getPedidoId()).isEqualTo(view.id());
    assertThat(criado.getClienteId()).isEqualTo("cli-1");
    assertThat(criado.getTotalCentavos()).isEqualTo(2_500);
    assertThat(criado.getMoeda()).isEqualTo("BRL");
    assertThat(criado.getVersao()).isZero();
    assertThat(criado.getItens())
        .containsExactly(
            ItemPedido.newBuilder()
                .setProdutoId("p1")
                .setSku("SKU-p1")
                .setQuantidade(2)
                .setPrecoUnitarioCentavos(1_250)
                .build());
  }

  @Test
  void criarSemTenantNoContextoFalhaAntesDeTocarNoBanco() {
    assertThatThrownBy(() -> service.criar("cli-1", "chave-0001", pedidoDe("p1", 1)))
        .isInstanceOf(MissingTenantException.class);
    verify(mongo, never()).insert(any(PedidoDocument.class));
  }

  @Test
  void tenantSuspensoNaoCriaPedidoMasAtivoOuDesconhecidoCria() {
    catalogo(produto("p1", 100, "BRL", true));
    when(mongo.findOne(any(Query.class), eq(TenantSituacao.class)))
        .thenReturn(new TenantSituacao("acme", false, 2));
    assertThatThrownBy(() -> comoAcme(() -> service.criar("c", "chave-0001", pedidoDe("p1", 1))))
        .isInstanceOf(PedidosExceptions.TenantSuspenso.class);
    verify(mongo, never()).insert(any(PedidoDocument.class));

    when(mongo.findOne(any(Query.class), eq(TenantSituacao.class)))
        .thenReturn(new TenantSituacao("acme", true, 3));
    assertThat(comoAcme(() -> service.criar("c", "chave-0002", pedidoDe("p1", 1))).repetido())
        .isFalse();

    when(mongo.findOne(any(Query.class), eq(TenantSituacao.class))).thenReturn(null);
    assertThat(comoAcme(() -> service.criar("c", "chave-0003", pedidoDe("p1", 1))).repetido())
        .isFalse();
    assertThat(eventos).hasSize(2);
  }

  @Test
  void semIdempotencyKeyOuComChaveForaDoFormatoDa400SemGravar() {
    catalogo(produto("p1", 100, "BRL", true));
    for (String chave : new String[] {null, "curta", "com espaço"}) {
      assertThatThrownBy(() -> comoAcme(() -> service.criar("c", chave, pedidoDe("p1", 1))))
          .isInstanceOf(PedidosExceptions.RequisicaoInvalida.class)
          .hasMessageContaining("Idempotency-Key");
    }
    verify(mongo, never()).insert(any(PedidoDocument.class));
    assertThat(eventos).isEmpty();
  }

  @Test
  void mesmaChaveEMesmoCorpoDevolveOPedidoExistenteSemGravarNemPublicar() {
    NovoPedido corpo = pedidoDe("p1", 1);
    PedidoDocument existente =
        new PedidoDocument(
            "ped-1",
            "cli-1",
            "chave-0001",
            PedidoService.hash(corpo),
            List.of(new PedidoDocument.Item("p1", "SKU-p1", "Produto p1", 1, 900)),
            900,
            "BRL",
            AGORA_MS);
    existente.recusar("saldo insuficiente", AGORA_MS);
    pedidoNoBanco(existente);

    PedidoView.Criacao criacao = comoAcme(() -> service.criar("cli-1", "chave-0001", corpo));

    assertThat(criacao.repetido()).isTrue();
    assertThat(criacao.pedido().id()).isEqualTo("ped-1");
    assertThat(criacao.pedido().total().centavos()).isEqualTo(900);
    // Quem repete a criação é o comprador: o motivo da recusa continua escondido.
    assertThat(criacao.pedido().historico().get(1).detalhe()).isNull();
    verify(mongo, never()).insert(any(PedidoDocument.class));
    verify(mongo, never()).find(any(Query.class), eq(ProdutoLocal.class));
    assertThat(eventos).isEmpty();
  }

  @Test
  void mesmaChaveComOutroCorpoDa409ChaveReutilizada() {
    pedidoNoBanco(gravado("ped-1", "cli-1", StatusPedido.PENDENTE));

    assertThatThrownBy(
            () -> comoAcme(() -> service.criar("cli-1", "chave-0001", pedidoDe("p1", 2))))
        .isInstanceOf(PedidosExceptions.ChaveReutilizada.class);
    verify(mongo, never()).insert(any(PedidoDocument.class));
    assertThat(eventos).isEmpty();
  }

  @Test
  void produtoRepetidoNoCorpoDa400PedindoParaSomarAsQuantidades() {
    catalogo(produto("p1", 100, "BRL", true));
    assertThatThrownBy(
            () -> comoAcme(() -> service.criar("c", "chave-0001", pedidoDe("p1", 1, "p1", 2))))
        .isInstanceOf(PedidosExceptions.RequisicaoInvalida.class)
        .hasMessageContaining("'p1'")
        .hasMessageContaining("some as quantidades");
    verify(mongo, never()).insert(any(PedidoDocument.class));
  }

  @Test
  void produtoInexistenteInativoOuSemPrecoDa409ListandoTodosNaOrdemDoPedido() {
    ProdutoLocal semPreco = new ProdutoLocal("acme", "p4");
    semPreco.aplicarProduto("SKU-p4", "Sem preço", true, 1);
    catalogo(produto("p1", 100, "BRL", true), produto("p2", 100, "BRL", false), semPreco);

    assertThatThrownBy(
            () ->
                comoAcme(
                    () ->
                        service.criar(
                            "c", "chave-0001", pedidoDe("p4", 1, "p1", 1, "p3", 1, "p2", 1))))
        .isInstanceOfSatisfying(
            PedidosExceptions.ProdutoIndisponivel.class,
            e -> assertThat(e.produtos()).containsExactly("p4", "p3", "p2"));
    verify(mongo, never()).insert(any(PedidoDocument.class));
    assertThat(eventos).isEmpty();
  }

  @Test
  void produtosComMoedasDiferentesDa400SugerindoUmPedidoPorMoeda() {
    catalogo(produto("p1", 100, "USD", true), produto("p2", 100, "BRL", true));
    assertThatThrownBy(
            () -> comoAcme(() -> service.criar("c", "chave-0001", pedidoDe("p1", 1, "p2", 1))))
        .isInstanceOf(PedidosExceptions.RequisicaoInvalida.class)
        .hasMessageContaining("(BRL, USD)");
    verify(mongo, never()).insert(any(PedidoDocument.class));
  }

  @Test
  void totalQueEstouraOLongDa400EmVezDeGravarValorErrado() {
    catalogo(produto("p1", Long.MAX_VALUE / 2, "BRL", true));
    assertThatThrownBy(() -> comoAcme(() -> service.criar("c", "chave-0001", pedidoDe("p1", 3))))
        .isInstanceOf(PedidosExceptions.RequisicaoInvalida.class)
        .hasMessageContaining("grande demais");

    catalogo(produto("p1", Long.MAX_VALUE - 10, "BRL", true), produto("p2", 11, "BRL", true));
    assertThatThrownBy(
            () -> comoAcme(() -> service.criar("c", "chave-0002", pedidoDe("p1", 1, "p2", 1))))
        .isInstanceOf(PedidosExceptions.RequisicaoInvalida.class);
    verify(mongo, never()).insert(any(PedidoDocument.class));
  }

  // ---------------------------------------------------------------- leitura

  @Test
  void obterDevolveOPedidoEEscondeOMotivoDaRecusaSoDoComprador() {
    PedidoDocument doc = gravado("ped-1", "cli-1", StatusPedido.PENDENTE);
    doc.recusar("cartão bloqueado", AGORA_MS);
    pedidoNoBanco(doc);

    PedidoView comprador = comoAcme(() -> service.obter("ped-1", "cli-1"));
    PedidoView gestor = comoAcme(() -> service.obter("ped-1", null));

    assertThat(comprador.id()).isEqualTo("ped-1");
    assertThat(comprador.historico().get(1).detalhe()).isNull();
    assertThat(gestor.historico().get(1).detalhe()).isEqualTo("cartão bloqueado");
  }

  @Test
  void compradorSoBuscaOPedidoDoProprioCliente() {
    pedidoNoBanco(gravado("ped-1", "cli-1", StatusPedido.PENDENTE));

    comoAcme(() -> service.obter("ped-1", "cli-1"));
    comoAcme(() -> service.documento("ped-1", null));

    ArgumentCaptor<Query> consultas = ArgumentCaptor.forClass(Query.class);
    verify(mongo, org.mockito.Mockito.times(2))
        .findOne(consultas.capture(), eq(PedidoDocument.class));
    assertThat(consultas.getAllValues().get(0).getQueryObject().toString())
        .contains("clienteId=cli-1")
        .contains("tenantId=acme");
    assertThat(consultas.getAllValues().get(1).getQueryObject().toString())
        .doesNotContain("clienteId");
  }

  @Test
  void pedidoAusenteOuDeOutroClienteDa404() {
    assertThatThrownBy(() -> comoAcme(() -> service.obter("ped-x", "cli-2")))
        .isInstanceOf(PedidosExceptions.NaoEncontrado.class)
        .hasMessageContaining("ped-x");
    assertThatThrownBy(() -> comoAcme(() -> service.documento("ped-x", null)))
        .isInstanceOf(PedidosExceptions.NaoEncontrado.class);
    assertThatThrownBy(() -> comoAcme(() -> service.cancelar("ped-x", null)))
        .isInstanceOf(PedidosExceptions.NaoEncontrado.class);
    assertThat(eventos).isEmpty();
  }

  @Test
  void documentoDevolveOPedidoComAVersao() {
    PedidoDocument doc = gravado("ped-1", "cli-1", StatusPedido.PENDENTE);
    pedidoNoBanco(doc);
    assertThat(comoAcme(() -> service.documento("ped-1", "cli-1"))).isSameAs(doc);
  }

  // ---------------------------------------------------------------- cancelamento

  @Test
  void clienteCancelaComSolicitadoPeloClienteEPublicaPedidoCancelado() {
    pedidoNoBanco(gravado("ped-1", "cli-1", StatusPedido.CONFIRMADO));

    PedidoView view = comoAcme(() -> service.cancelar("ped-1", "cli-1"));

    assertThat(view.status()).isEqualTo(StatusPedido.CANCELADO);
    assertThat(view.motivoCancelamento()).isEqualTo(MotivoCancelamento.SOLICITADO_PELO_CLIENTE);
    assertThat(view.atualizadoEm()).isEqualTo(AGORA_MS);
    verify(mongo).save(any(PedidoDocument.class));
    assertThat(agregados).containsExactly("ped-1");
    PedidoCancelado cancelado = (PedidoCancelado) eventos.getFirst();
    assertThat(cancelado.getMotivo())
        .isEqualTo(br.dev.plataforma.contracts.pedidos.MotivoCancelamento.SOLICITADO_PELO_CLIENTE);
    assertThat(cancelado.getPedidoId()).isEqualTo("ped-1");
    assertThat(cancelado.getTenantId()).isEqualTo("acme");
    assertThat(cancelado.getOccurredAt()).isEqualTo(AGORA_MS);
    assertThat(cancelado.getEventId()).isNotNull();
    // A versão do evento é a do documento gravado pelo cancelamento (3 + 1).
    assertThat(cancelado.getVersao()).isEqualTo(4);
  }

  @Test
  void gestorCancelaComCanceladoPeloTenantEVeOMotivoDaRecusa() {
    PedidoDocument doc = gravado("ped-1", "cli-1", StatusPedido.PENDENTE);
    doc.recusar("antifraude", AGORA_MS);
    pedidoNoBanco(doc);

    PedidoView view = comoAcme(() -> service.cancelar("ped-1", null));

    assertThat(view.motivoCancelamento()).isEqualTo(MotivoCancelamento.CANCELADO_PELO_TENANT);
    assertThat(view.historico().get(1).detalhe()).isEqualTo("antifraude");
    assertThat(((PedidoCancelado) eventos.getFirst()).getMotivo().name())
        .isEqualTo("CANCELADO_PELO_TENANT");
  }

  @Test
  void cancelarPedidoJaCanceladoDa409SemGravarNemPublicar() {
    pedidoNoBanco(gravado("ped-1", "cli-1", StatusPedido.CANCELADO));

    assertThatThrownBy(() -> comoAcme(() -> service.cancelar("ped-1", "cli-1")))
        .isInstanceOf(PedidosExceptions.JaCancelado.class)
        .hasMessageContaining("ped-1");
    verify(mongo, never()).save(any(PedidoDocument.class));
    assertThat(eventos).isEmpty();
  }

  // ---------------------------------------------------------------- saga (consumidores)

  @Test
  void pagamentoAprovadoConfirmaOPendenteEPublicaPedidoConfirmado() {
    pedidoNoBanco(gravado("ped-1", "cli-1", StatusPedido.PENDENTE));

    comoAcme(
        () -> {
          service.confirmarPagamento("ped-1", "pag-9");
          return null;
        });

    ArgumentCaptor<PedidoDocument> salvo = ArgumentCaptor.forClass(PedidoDocument.class);
    verify(mongo).save(salvo.capture());
    assertThat(salvo.getValue().getStatus()).isEqualTo(StatusPedido.CONFIRMADO);
    assertThat(salvo.getValue().getPagamentoId()).isEqualTo("pag-9");
    assertThat(salvo.getValue().getAtualizadoEm()).isEqualTo(AGORA_MS);
    assertThat(agregados).containsExactly("ped-1");
    PedidoConfirmado confirmado = (PedidoConfirmado) eventos.getFirst();
    assertThat(confirmado.getPedidoId()).isEqualTo("ped-1");
    assertThat(confirmado.getPagamentoId()).isEqualTo("pag-9");
    assertThat(confirmado.getTenantId()).isEqualTo("acme");
    assertThat(confirmado.getOccurredAt()).isEqualTo(AGORA_MS);
    assertThat(confirmado.getVersao()).isEqualTo(4);
    assertThat(confirmado.getEventId()).isNotNull();
  }

  @Test
  void pagamentoAprovadoDePedidoQueJaSaiuDePendenteNaoMudaNada() {
    // A consulta só traz PENDENTE: pedido cancelado ou já confirmado não volta.
    pedidoNoBanco(null);
    comoAcme(
        () -> {
          service.confirmarPagamento("ped-1", "pag-9");
          service.recusarPagamento("ped-1", "sem saldo");
          return null;
        });
    assertThat(comoAcme(() -> service.expirar("ped-1"))).isFalse();

    verify(mongo, never()).save(any(PedidoDocument.class));
    assertThat(eventos).isEmpty();
    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo, org.mockito.Mockito.atLeastOnce())
        .findOne(consulta.capture(), eq(PedidoDocument.class));
    assertThat(consulta.getValue().getQueryObject().toString()).contains("PENDENTE");
  }

  @Test
  void pagamentoRecusadoAnotaOMotivoECancelaComPagamentoRecusado() {
    pedidoNoBanco(gravado("ped-1", "cli-1", StatusPedido.PENDENTE));

    comoAcme(
        () -> {
          service.recusarPagamento("ped-1", "saldo insuficiente");
          return null;
        });

    ArgumentCaptor<PedidoDocument> salvo = ArgumentCaptor.forClass(PedidoDocument.class);
    verify(mongo).save(salvo.capture());
    assertThat(salvo.getValue().getStatus()).isEqualTo(StatusPedido.CANCELADO);
    assertThat(salvo.getValue().getMotivoCancelamento())
        .isEqualTo(MotivoCancelamento.PAGAMENTO_RECUSADO);
    assertThat(salvo.getValue().marcos())
        .extracting(PedidoDocument.Marco::tipo, PedidoDocument.Marco::detalhe)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(TipoMarco.CRIADO, null),
            org.assertj.core.groups.Tuple.tuple(TipoMarco.RECUSADO, "saldo insuficiente"),
            org.assertj.core.groups.Tuple.tuple(TipoMarco.CANCELADO, "PAGAMENTO_RECUSADO"));
    assertThat(((PedidoCancelado) eventos.getFirst()).getMotivo().name())
        .isEqualTo("PAGAMENTO_RECUSADO");
  }

  @Test
  void expirarCancelaOPendenteComExpirado() {
    pedidoNoBanco(gravado("ped-1", "cli-1", StatusPedido.PENDENTE));

    assertThat(comoAcme(() -> service.expirar("ped-1"))).isTrue();

    assertThat(((PedidoCancelado) eventos.getFirst()).getMotivo().name()).isEqualTo("EXPIRADO");
    assertThat(agregados).containsExactly("ped-1");
  }

  @Test
  void estornoEntraNaLinhaDoTempoUmaVezSemMudarStatusNemPublicar() {
    PedidoDocument doc = gravado("ped-1", "cli-1", StatusPedido.CANCELADO);
    pedidoNoBanco(doc);

    comoAcme(
        () -> {
          service.registrarEstorno("ped-1", "pag-1");
          return null;
        });
    verify(mongo).save(doc);
    comoAcme(
        () -> {
          service.registrarEstorno("ped-1", "pag-1"); // reentrega
          return null;
        });

    verify(mongo, org.mockito.Mockito.times(1)).save(doc);
    assertThat(doc.getStatus()).isEqualTo(StatusPedido.CANCELADO);
    assertThat(doc.marcos().getLast())
        .isEqualTo(new PedidoDocument.Marco(TipoMarco.ESTORNADO, AGORA_MS, "pag-1"));
    assertThat(eventos).isEmpty();
  }

  @Test
  void estornoDePedidoDesconhecidoEIgnorado() {
    comoAcme(
        () -> {
          service.registrarEstorno("ped-x", "pag-1");
          return null;
        });
    verify(mongo, never()).save(any(PedidoDocument.class));
  }

  // ---------------------------------------------------------------- listagem

  private void listaDoBanco(int quantos) {
    List<PedidoDocument> docs = new ArrayList<>();
    for (int i = 0; i < quantos; i++) {
      PedidoDocument doc = gravado("ped-" + i, "cli-1", StatusPedido.PENDENTE);
      doc.recusar("motivo-" + i, AGORA_MS);
      docs.add(doc);
    }
    when(mongo.find(any(Query.class), eq(PedidoDocument.class))).thenReturn(docs);
  }

  @Test
  void limiteForaDe1a100Da400() {
    for (int limite : new int[] {0, -1, 101}) {
      assertThatThrownBy(() -> comoAcme(() -> service.listar(null, null, null, limite)))
          .isInstanceOf(PedidosExceptions.RequisicaoInvalida.class)
          .hasMessage("limite deve ficar entre 1 e 100.");
    }
    listaDoBanco(0);
    assertThat(comoAcme(() -> service.listar(null, null, null, 1)).itens()).isEmpty();
    assertThat(comoAcme(() -> service.listar(null, null, null, 100)).proximoCursor()).isNull();
  }

  @Test
  void paginaPedeUmAMaisParaSaberSeHaProximaEOCursorApontaOUltimoDaPagina() {
    listaDoBanco(3);

    PedidoView.Pagina pagina = comoAcme(() -> service.listar(null, null, null, 2));

    assertThat(pagina.itens()).extracting(PedidoView::id).containsExactly("ped-0", "ped-1");
    assertThat(PedidoService.Cursor.decodificar(pagina.proximoCursor()))
        .isEqualTo(new PedidoService.Cursor(Instant.parse("2026-12-01T09:00:00Z"), "ped-1"));
    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(consulta.capture(), eq(PedidoDocument.class));
    assertThat(consulta.getValue().getLimit()).isEqualTo(3);
    assertThat(consulta.getValue().getSortObject().toJson())
        .isEqualTo("{\"criadoEm\": -1, \"_id\": -1}");
  }

  @Test
  void ultimaPaginaNaoTemCursor() {
    listaDoBanco(2);
    PedidoView.Pagina pagina = comoAcme(() -> service.listar(null, null, null, 2));
    assertThat(pagina.itens()).hasSize(2);
    assertThat(pagina.proximoCursor()).isNull();
  }

  @Test
  void listagemDoCompradorFiltraPeloClienteEEscondeOMotivoDaRecusa() {
    listaDoBanco(1);

    PedidoView.Pagina comprador =
        comoAcme(() -> service.listar("cli-1", StatusPedido.PENDENTE, null, 10));
    PedidoView.Pagina gestor = comoAcme(() -> service.listar(null, null, "", 10));

    assertThat(comprador.itens().getFirst().historico().get(1).detalhe()).isNull();
    assertThat(gestor.itens().getFirst().historico().get(1).detalhe()).isEqualTo("motivo-0");
    ArgumentCaptor<Query> consultas = ArgumentCaptor.forClass(Query.class);
    verify(mongo, org.mockito.Mockito.times(2)).find(consultas.capture(), eq(PedidoDocument.class));
    String doComprador = consultas.getAllValues().get(0).getQueryObject().toString();
    assertThat(doComprador)
        .contains("tenantId=acme")
        .contains("clienteId=cli-1")
        .contains("status=PENDENTE");
    String doGestor = consultas.getAllValues().get(1).getQueryObject().toString();
    assertThat(doGestor).doesNotContain("clienteId").doesNotContain("status").doesNotContain("$or");
  }

  @Test
  void cursorEntraNoFiltroComoCriadoEmMenorOuEmpateComIdMenor() {
    listaDoBanco(0);
    String cursor = new PedidoService.Cursor(Instant.ofEpochMilli(1_000), "ped-9").codificar();

    comoAcme(() -> service.listar(null, null, cursor, 10));

    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(consulta.capture(), eq(PedidoDocument.class));
    assertThat(consulta.getValue().getQueryObject().toString())
        .contains("$or")
        .contains("$lt")
        .contains("ped-9");
  }

  @Test
  void hashMudaComAOrdemDosItensEComOProduto() {
    assertThat(PedidoService.hash(pedidoDe("p1", 1, "p2", 1)))
        .isNotEqualTo(PedidoService.hash(pedidoDe("p2", 1, "p1", 1)))
        .isNotEqualTo(PedidoService.hash(pedidoDe("p1", 1, "p3", 1)))
        .matches("[0-9a-f]{64}");
  }
}
