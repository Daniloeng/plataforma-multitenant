package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.dev.plataforma.core.IsolationLevel;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.isolation.TenantPlacement;
import br.dev.plataforma.spring.isolation.TenantPlacements;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.GravadorSse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Linha do tempo (ADR-0013) vista pelo cliente SSE: o que chega, em que ordem, e quando a conexão
 * libera a vaga. O change stream de verdade fica com o {@code PedidosServiceIT}; aqui as mudanças
 * entram por {@link LinhaDoTempo#publicar} e pelo batimento.
 */
class LinhaDoTempoEnvioTest {

  private static final Duration ESPERA = Duration.ofSeconds(5);

  private final MongoTemplate mongo = mock(MongoTemplate.class);
  private final TenantPlacements mapa = mock(TenantPlacements.class);

  @SuppressWarnings("unchecked")
  private final ObjectProvider<TenantPlacements> provedor = mock(ObjectProvider.class);

  private final LinhaDoTempo linha =
      new LinhaDoTempo(mongo, Duration.ofMinutes(5), Duration.ofSeconds(15), 2, 10, provedor);

  private static PedidoDocument pedido(String tenant, String id, Long versao) {
    PedidoDocument doc =
        new PedidoDocument(
            id,
            "cli",
            "chave-123",
            "h",
            List.of(new PedidoDocument.Item("p1", "SKU", "Caneta", 1, 100)),
            100,
            "BRL",
            Instant.parse("2026-11-26T10:00:00Z"));
    doc.setTenantId(tenant);
    ReflectionTestUtils.setField(doc, "version", versao);
    return doc;
  }

  private void ligar() {
    ReflectionTestUtils.setField(linha, "rodando", true);
  }

  private GravadorSse abrir(String tenant, String id, boolean veMotivo, PedidoDocument atual)
      throws Exception {
    return GravadorSse.conectar(linha.abrir(tenant, id, veMotivo, () -> atual));
  }

  @AfterEach
  void desligar() {
    linha.stop();
  }

  @Test
  void primeiroEventoEOEstadoAtualComNomePedidoEVersaoNoId() throws Exception {
    ligar();
    PedidoDocument atual = pedido("acme", "p1", 4L);
    atual.recusar("cartão bloqueado", Instant.parse("2026-11-26T10:01:00Z"));

    GravadorSse gestor = abrir("acme", "p1", true, atual);
    GravadorSse comprador = abrir("acme", "p1", false, atual);

    await().atMost(ESPERA).until(() -> gestor.versoes().size() == 1);
    await().atMost(ESPERA).until(() -> comprador.versoes().size() == 1);
    GravadorSse.Evento evento = gestor.eventos().getFirst();
    assertThat(evento.texto()).contains("event:pedido").contains("id:4");
    PedidoView doGestor = (PedidoView) evento.dados().getFirst();
    assertThat(doGestor.id()).isEqualTo("p1");
    assertThat(doGestor.historico().getLast().detalhe()).isEqualTo("cartão bloqueado");
    PedidoView doComprador = (PedidoView) comprador.eventos().getFirst().dados().getFirst();
    assertThat(doComprador.historico().getLast().detalhe()).isNull();
  }

  @Test
  void pedidoSemVersaoContaComoVersaoZero() throws Exception {
    ligar();
    assertThat(LinhaDoTempo.versaoDe(pedido("acme", "p1", null))).isZero();
    assertThat(LinhaDoTempo.versaoDe(pedido("acme", "p1", 7L))).isEqualTo(7);

    GravadorSse cliente = abrir("acme", "p1", true, pedido("acme", "p1", null));
    await().atMost(ESPERA).until(() -> cliente.versoes().equals(List.of(0L)));
  }

  @Test
  void soVersaoMaisNovaChegaAoCliente() throws Exception {
    ligar();
    GravadorSse cliente = abrir("acme", "p1", true, pedido("acme", "p1", 1L));
    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 1);

    linha.publicar(pedido("acme", "p1", 1L)); // repetida
    linha.publicar(pedido("acme", "p1", 0L)); // atrasada
    linha.publicar(pedido("acme", "p1", 3L));

    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 2);
    assertThat(cliente.versoes()).containsExactly(1L, 3L);
  }

  @Test
  void mudancaDoMesmoPedidoEmOutroTenantNaoChega() throws Exception {
    ligar();
    GravadorSse cliente = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 1);

    linha.publicar(pedido("globex", "p1", 9L));
    linha.publicar(pedido("acme", "p2", 9L));
    linha.publicar(pedido("acme", "p1", 2L));

    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 2);
    assertThat(cliente.versoes()).containsExactly(0L, 2L);
    assertThat(LinhaDoTempo.chave("acme", "p1")).isEqualTo("acme:p1");
  }

  @Test
  void batimentoReleNoTenantDoPedidoEMandaPing() throws Exception {
    ligar();
    AtomicReference<String> tenantDaReleitura = new AtomicReference<>();
    when(mongo.findOne(any(Query.class), eq(PedidoDocument.class)))
        .thenAnswer(
            inv -> {
              tenantDaReleitura.set(TenantContext.current().map(TenantId::value).orElse(null));
              return pedido("acme", "p1", 5L);
            });
    GravadorSse cliente = abrir("acme", "p1", true, pedido("acme", "p1", 1L));
    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 1);

    linha.bater();

    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 2 && cliente.pings() == 1);
    assertThat(cliente.versoes()).containsExactly(1L, 5L);
    assertThat(tenantDaReleitura.get()).isEqualTo("acme");
    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).findOne(consulta.capture(), eq(PedidoDocument.class));
    assertThat(consulta.getValue().getQueryObject().toString())
        .contains("tenantId=acme")
        .contains("p1");
  }

  @Test
  void batimentoComBancoForaSoMandaPing() throws Exception {
    ligar();
    when(mongo.findOne(any(Query.class), eq(PedidoDocument.class)))
        .thenThrow(new IllegalStateException("fora do ar"));
    GravadorSse cliente = abrir("acme", "p1", true, pedido("acme", "p1", 1L));
    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 1);

    linha.bater();

    await().atMost(ESPERA).until(() -> cliente.pings() == 1);
    assertThat(cliente.versoes()).containsExactly(1L);
  }

  @Test
  void clienteQueFoiEmboraLiberaAVagaDoTenant() throws Exception {
    ligar();
    GravadorSse primeiro = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    abrir("acme", "p2", true, pedido("acme", "p2", 0L));
    await().atMost(ESPERA).until(() -> primeiro.versoes().size() == 1);

    primeiro.clienteFoiEmbora();
    linha.publicar(pedido("acme", "p1", 1L));

    await().atMost(ESPERA).until(() -> linha.abertas() == 1);
    // A vaga voltou: o tenant (limite 2) abre outra.
    abrir("acme", "p3", true, pedido("acme", "p3", 0L));
    assertThat(linha.abertas()).isEqualTo(2);
  }

  @Test
  void falhaInesperadaNoEnvioEncerraComErro() throws Exception {
    ligar();
    GravadorSse cliente = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    await().atMost(ESPERA).until(() -> cliente.versoes().size() == 1);
    PedidoDocument quebrado = pedido("acme", "p1", 1L);
    ReflectionTestUtils.setField(quebrado, "itens", null); // PedidoView.of falha

    linha.publicar(quebrado);

    await().atMost(ESPERA).until(() -> cliente.erro() != null);
    assertThat(cliente.erro()).isInstanceOf(NullPointerException.class);
    assertThat(linha.abertas()).isZero();
  }

  @Test
  void timeoutConclusaoOuErroDaConexaoLiberamAVaga() throws Exception {
    ligar();
    GravadorSse porTimeout = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    GravadorSse concluida = abrir("acme", "p2", true, pedido("acme", "p2", 0L));
    GravadorSse comErro = abrir("globex", "g1", true, pedido("globex", "g1", 0L));
    assertThat(linha.abertas()).isEqualTo(3);

    porTimeout.dispararTimeout();
    assertThat(porTimeout.concluido()).isTrue();
    assertThat(linha.abertas()).isEqualTo(2);
    concluida.dispararConclusao();
    assertThat(linha.abertas()).isEqualTo(1);
    comErro.dispararErro(new java.io.IOException("reset"));
    assertThat(linha.abertas()).isZero();

    // Encerrar de novo não desconta duas vezes.
    concluida.dispararConclusao();
    assertThat(linha.abertas()).isZero();
    // O contador do tenant zerou: as duas vagas de acme estão livres.
    abrir("acme", "p3", true, pedido("acme", "p3", 0L));
    abrir("acme", "p4", true, pedido("acme", "p4", 0L));
    assertThatThrownBy(() -> abrir("acme", "p5", true, pedido("acme", "p5", 0L)))
        .isInstanceOf(LinhaDoTempo.MuitasConexoes.class)
        .hasMessage("O tenant já tem 2 linhas do tempo abertas; feche alguma.");
  }

  @Test
  void fecharUmaDeDuasConexoesDoTenantDeixaAOutraContando() throws Exception {
    ligar();
    GravadorSse a = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    abrir("acme", "p1", true, pedido("acme", "p1", 0L));

    a.dispararConclusao();

    abrir("acme", "p2", true, pedido("acme", "p2", 0L));
    assertThatThrownBy(() -> abrir("acme", "p3", true, pedido("acme", "p3", 0L)))
        .isInstanceOf(LinhaDoTempo.MuitasConexoes.class);
  }

  @Test
  void pararEncerraAsConexoesZeraOsContadoresERecusaNovas() throws Exception {
    ligar();
    GravadorSse cliente = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    abrir("acme", "p2", true, pedido("acme", "p2", 0L));
    assertThat(linha.isRunning()).isTrue();

    linha.stop();

    assertThat(cliente.concluido()).isTrue();
    assertThat(linha.isRunning()).isFalse();
    assertThat(linha.abertas()).isZero();
    assertThatThrownBy(() -> abrir("acme", "p3", true, pedido("acme", "p3", 0L)))
        .isInstanceOf(LinhaDoTempo.Indisponivel.class);
    linha.publicar(pedido("acme", "p1", 3L)); // ninguém mais acompanha

    ligar();
    abrir("acme", "p3", true, pedido("acme", "p3", 0L));
    abrir("acme", "p4", true, pedido("acme", "p4", 0L));
    assertThat(linha.abertas()).isEqualTo(2);
  }

  private static TenantPlacement dedicado(String tenant) {
    return new TenantPlacement(
        TenantId.of(tenant),
        IsolationLevel.SILO,
        "pedidos_t_" + tenant,
        TenantPlacement.Status.READY,
        null,
        null,
        null,
        0,
        1);
  }

  @Test
  void escutaADatabasePadraoEAsDedicadas() {
    ReflectionTestUtils.setField(linha, "databasePadrao", "pedidos");
    assertThat(linha.databases()).containsExactly("pedidos");

    when(provedor.getIfAvailable()).thenReturn(mapa);
    when(mapa.dedicated()).thenReturn(List.of(dedicado("globex"), dedicado("acme")));

    assertThat(linha.databases()).containsExactly("pedidos", "pedidos_t_acme", "pedidos_t_globex");
  }

  @Test
  void abrirConsultaADatabaseDoTenantEBatimentoProcuraDatabasesNovas() throws Exception {
    ligar();
    when(provedor.getIfAvailable()).thenReturn(mapa);
    when(mapa.of(TenantId.of("acme"))).thenReturn(dedicado("acme"));

    abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    verify(mapa).of(TenantId.of("acme"));

    linha.bater();
    verify(mapa).dedicated();
  }

  @Test
  void batimentoForaDoArNaoProcuraDatabases() {
    when(provedor.getIfAvailable()).thenReturn(mapa);
    linha.bater();
    verify(mapa, never()).dedicated();
  }

  @Test
  void saudeAvisaQueOChangeStreamEstaReabrindoSemDerrubar() throws Exception {
    ligar();
    abrir("acme", "p1", true, pedido("acme", "p1", 0L));

    var saude = linha.health();

    assertThat(saude.getStatus().getCode()).isEqualTo("UP");
    assertThat(saude.getDetails())
        .containsEntry("changeStream", "reabrindo")
        .containsEntry("databases", 0)
        .containsEntry("conexoes", 1);
  }

  @Test
  void saudeComChangeStreamsAtivosOuUmCaido() {
    var ativa = mock(org.springframework.data.mongodb.core.messaging.Subscription.class);
    var caida = mock(org.springframework.data.mongodb.core.messaging.Subscription.class);
    when(ativa.isActive()).thenReturn(true);
    @SuppressWarnings("unchecked")
    java.util.Map<String, org.springframework.data.mongodb.core.messaging.Subscription> streams =
        (java.util.Map<String, org.springframework.data.mongodb.core.messaging.Subscription>)
            ReflectionTestUtils.getField(linha, "changeStreams");

    streams.put("pedidos", ativa);
    assertThat(linha.health().getDetails())
        .containsEntry("changeStream", "ativo")
        .containsEntry("databases", 1);

    streams.put("pedidos_t_acme", caida);
    assertThat(linha.health().getDetails()).containsEntry("changeStream", "reabrindo");
  }

  @Test
  void abrirDevolveOEmissorDaConexao() throws Exception {
    ligar();
    SseEmitter emitter = linha.abrir("acme", "p1", true, () -> pedido("acme", "p1", 0L));
    assertThat(emitter).isNotNull();
    assertThat(emitter.getTimeout()).isEqualTo(Duration.ofMinutes(5).toMillis());
  }

  @Test
  void tenantCheioContinuaCheioATeAlguemFechar() throws Exception {
    ligar();
    abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    abrir("acme", "p2", true, pedido("acme", "p2", 0L));

    for (int tentativa = 0; tentativa < 2; tentativa++) {
      assertThatThrownBy(() -> abrir("acme", "p3", true, pedido("acme", "p3", 0L)))
          .isInstanceOf(LinhaDoTempo.MuitasConexoes.class);
    }
    assertThat(linha.abertas()).isEqualTo(2);
  }

  @Test
  void duasAbasNoMesmoPedidoFecharUmaNaoDesligaAOutra() throws Exception {
    ligar();
    GravadorSse aba1 = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    GravadorSse aba2 = abrir("acme", "p1", true, pedido("acme", "p1", 0L));
    await().atMost(ESPERA).until(() -> aba2.versoes().size() == 1);

    aba1.dispararConclusao();
    linha.publicar(pedido("acme", "p1", 1L));

    await().atMost(ESPERA).until(() -> aba2.versoes().size() == 2);
    assertThat(aba2.versoes()).containsExactly(0L, 1L);
  }

  @Test
  void pararEsqueceOsChangeStreams() {
    @SuppressWarnings("unchecked")
    java.util.Map<String, org.springframework.data.mongodb.core.messaging.Subscription> streams =
        (java.util.Map<String, org.springframework.data.mongodb.core.messaging.Subscription>)
            ReflectionTestUtils.getField(linha, "changeStreams");
    streams.put(
        "pedidos", mock(org.springframework.data.mongodb.core.messaging.Subscription.class));

    linha.stop();

    assertThat(linha.health().getDetails()).containsEntry("databases", 0);
  }
}
