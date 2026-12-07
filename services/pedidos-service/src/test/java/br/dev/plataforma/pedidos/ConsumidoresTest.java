package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.dev.plataforma.contracts.catalogo.PrecoAlterado;
import br.dev.plataforma.contracts.catalogo.ProdutoAlterado;
import br.dev.plataforma.contracts.pagamentos.PagamentoAprovado;
import br.dev.plataforma.contracts.pagamentos.PagamentoEstornado;
import br.dev.plataforma.contracts.pagamentos.PagamentoRecusado;
import br.dev.plataforma.contracts.tenants.NivelIsolamento;
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracts.tenants.TenantAlterado;
import br.dev.plataforma.contracts.tenants.TenantCriado;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.events.EventSubscriber;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Consumidores do pedidos-service: o nome de cada assinatura e o efeito de cada evento. A
 * deduplicação por eventId e a transação são do {@link EventSubscriber} (testados na lib e no IT);
 * aqui fica a regra da cópia local com versão (R05) e o encaminhamento para a saga.
 */
class ConsumidoresTest {

  private static final TenantId ACME = TenantId.of("acme");

  private final EventSubscriber subscriber = mock(EventSubscriber.class);
  private final MongoOperations mongo = mock(MongoOperations.class);
  private final PedidoService pedidos = mock(PedidoService.class);

  /** Efeito registrado por nome de consumidor. */
  private final Map<String, Consumer<Object>> efeitos = new HashMap<>();

  private final Map<String, Class<?>> tipos = new HashMap<>();

  @BeforeEach
  @SuppressWarnings("unchecked")
  void capturaRegistros() {
    when(subscriber.on(any(), anyString(), any()))
        .thenAnswer(
            inv -> {
              tipos.put(inv.getArgument(1), inv.getArgument(0));
              efeitos.put(inv.getArgument(1), inv.getArgument(2));
              return subscriber;
            });
  }

  private void entrega(String consumidor, Object evento) {
    TenantContext.runAs(ACME, () -> efeitos.get(consumidor).accept(evento));
  }

  // ---------------------------------------------------------------- catálogo

  private static ProdutoAlterado produtoAlterado(boolean ativo, long versao) {
    return ProdutoAlterado.newBuilder()
        .setEventId(UUID.randomUUID())
        .setTenantId("acme")
        .setOccurredAt(Instant.parse("2026-12-01T10:00:00Z"))
        .setProdutoId("p1")
        .setSku("SKU-1")
        .setNome("Caneta")
        .setAtivo(ativo)
        .setVersao(versao)
        .build();
  }

  private static PrecoAlterado precoAlterado(long centavos, long versao) {
    return PrecoAlterado.newBuilder()
        .setEventId(UUID.randomUUID())
        .setTenantId("acme")
        .setOccurredAt(Instant.parse("2026-12-01T10:00:00Z"))
        .setProdutoId("p1")
        .setSku("SKU-1")
        .setPrecoCentavos(centavos)
        .setMoeda("BRL")
        .setVersao(versao)
        .build();
  }

  private void ligaCatalogo() {
    new CatalogoEventos().catalogoEventHandlers(subscriber, mongo).afterSingletonsInstantiated();
  }

  @Test
  void catalogoAssinaProdutoEPrecoAlteradoComNomesFixos() {
    ligaCatalogo();
    assertThat(tipos)
        .containsEntry("produto-alterado", ProdutoAlterado.class)
        .containsEntry("preco-alterado", PrecoAlterado.class);
  }

  @Test
  void primeiroProdutoAlteradoInsereACopiaLocal() {
    ligaCatalogo();
    entrega("produto-alterado", produtoAlterado(true, 0));

    ArgumentCaptor<ProdutoLocal> inserido = ArgumentCaptor.forClass(ProdutoLocal.class);
    verify(mongo).insert(inserido.capture());
    verify(mongo, never()).save(any());
    assertThat(inserido.getValue().getId()).isEqualTo("acme:p1");
    assertThat(inserido.getValue().getTenantId()).isEqualTo("acme");
    assertThat(inserido.getValue().getNome()).isEqualTo("Caneta");
    assertThat(inserido.getValue().isAtivo()).isTrue();
    assertThat(inserido.getValue().getVersaoProduto()).isZero();
  }

  @Test
  void precoAlteradoMaisNovoAtualizaACopiaExistente() {
    ProdutoLocal atual = new ProdutoLocal("acme", "p1");
    atual.aplicarProduto("SKU-1", "Caneta", true, 2);
    when(mongo.findOne(any(Query.class), eq(ProdutoLocal.class))).thenReturn(atual);
    ligaCatalogo();

    entrega("preco-alterado", precoAlterado(1_990, 7));

    verify(mongo).save(atual);
    verify(mongo, never()).insert(any(ProdutoLocal.class));
    assertThat(atual.getPrecoCentavos()).isEqualTo(1_990);
    assertThat(atual.getMoeda()).isEqualTo("BRL");
    assertThat(atual.getVersaoPreco()).isEqualTo(7);
    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).findOne(consulta.capture(), eq(ProdutoLocal.class));
    assertThat(consulta.getValue().getQueryObject().toString())
        .contains("tenantId=acme")
        .contains("acme:p1");
  }

  @Test
  void eventoDoCatalogoComVersaoMenorOuIgualNaoGrava() {
    ProdutoLocal atual = new ProdutoLocal("acme", "p1");
    atual.aplicarProduto("SKU-1", "Caneta", true, 4);
    atual.aplicarPreco("SKU-1", 500, "BRL", 4);
    when(mongo.findOne(any(Query.class), eq(ProdutoLocal.class))).thenReturn(atual);
    ligaCatalogo();

    entrega("produto-alterado", produtoAlterado(false, 4));
    entrega("preco-alterado", precoAlterado(1, 3));

    verify(mongo, never()).save(any());
    verify(mongo, never()).insert(any(ProdutoLocal.class));
    assertThat(atual.isAtivo()).isTrue();
    assertThat(atual.getPrecoCentavos()).isEqualTo(500);
  }

  @Test
  void aplicarRecusadoEmProdutoNovoNaoInsere() {
    TenantContext.runAs(ACME, () -> CatalogoEventos.aplicar(mongo, "acme", "p9", p -> false));
    verify(mongo, never()).insert(any(ProdutoLocal.class));
    verify(mongo, never()).save(any());
  }

  // ---------------------------------------------------------------- tenants

  private void ligaTenants() {
    new TenantEventos().tenantEventHandlers(subscriber, mongo).afterSingletonsInstantiated();
  }

  private static TenantCriado tenantCriado(long versao) {
    return TenantCriado.newBuilder()
        .setEventId(UUID.randomUUID())
        .setTenantId("acme")
        .setOccurredAt(Instant.parse("2026-12-01T10:00:00Z"))
        .setNome("ACME")
        .setPlano(Plano.GRATUITO)
        .setNivelIsolamento(NivelIsolamento.POOL)
        .setVersao(versao)
        .build();
  }

  private static TenantAlterado tenantAlterado(boolean ativo, long versao) {
    return TenantAlterado.newBuilder()
        .setEventId(UUID.randomUUID())
        .setTenantId("acme")
        .setOccurredAt(Instant.parse("2026-12-01T10:00:00Z"))
        .setNome("ACME")
        .setPlano(Plano.GRATUITO)
        .setNivelIsolamento(NivelIsolamento.POOL)
        .setAtivo(ativo)
        .setVersao(versao)
        .build();
  }

  @Test
  void tenantsAssinaCriadoEAlteradoComNomesFixos() {
    ligaTenants();
    assertThat(tipos)
        .containsEntry("tenant-criado", TenantCriado.class)
        .containsEntry("tenant-alterado", TenantAlterado.class);
  }

  @Test
  void tenantCriadoInsereATenantAtivo() {
    ligaTenants();
    entrega("tenant-criado", tenantCriado(0));

    ArgumentCaptor<TenantSituacao> inserido = ArgumentCaptor.forClass(TenantSituacao.class);
    verify(mongo).insert(inserido.capture());
    assertThat(inserido.getValue().getId()).isEqualTo("acme");
    assertThat(inserido.getValue().getTenantId()).isEqualTo("acme");
    assertThat(inserido.getValue().isAtivo()).isTrue();
    assertThat(inserido.getValue().getVersao()).isZero();
  }

  @Test
  void tenantAlteradoMaisNovoSubstituiASituacaoGuardada() {
    when(mongo.findOne(any(Query.class), eq(TenantSituacao.class)))
        .thenReturn(new TenantSituacao("acme", true, 1));
    ligaTenants();

    entrega("tenant-alterado", tenantAlterado(false, 2));

    ArgumentCaptor<TenantSituacao> novo = ArgumentCaptor.forClass(TenantSituacao.class);
    verify(mongo).findAndReplace(any(Query.class), novo.capture());
    assertThat(novo.getValue().isAtivo()).isFalse();
    assertThat(novo.getValue().getVersao()).isEqualTo(2);
    verify(mongo, never()).insert(any(TenantSituacao.class));
  }

  @Test
  void eventoDeTenantComVersaoMenorOuIgualEIgnorado() {
    when(mongo.findOne(any(Query.class), eq(TenantSituacao.class)))
        .thenReturn(new TenantSituacao("acme", false, 3));
    ligaTenants();

    entrega("tenant-criado", tenantCriado(0));
    entrega("tenant-alterado", tenantAlterado(true, 3));

    verify(mongo, never()).insert(any(TenantSituacao.class));
    verify(mongo, never()).findAndReplace(any(Query.class), any(TenantSituacao.class));
  }

  @Test
  void situacaoDoTenantMudaDeTenantSoPeloSetter() {
    TenantSituacao s = new TenantSituacao("acme", true, 1);
    s.setTenantId("globex");
    assertThat(s.getTenantId()).isEqualTo("globex");
    assertThat(s.getId()).isEqualTo("acme");
  }

  // ---------------------------------------------------------------- pagamentos (saga)

  private void ligaPagamentos() {
    new PagamentoEventos()
        .pagamentoEventHandlers(subscriber, pedidos)
        .afterSingletonsInstantiated();
  }

  @Test
  void pagamentosAssinaAprovadoRecusadoEEstornadoComNomesFixos() {
    ligaPagamentos();
    assertThat(tipos)
        .containsEntry("pagamento-aprovado", PagamentoAprovado.class)
        .containsEntry("pagamento-recusado", PagamentoRecusado.class)
        .containsEntry("pagamento-estornado", PagamentoEstornado.class);
    verifyNoInteractions(pedidos);
  }

  @Test
  void eventosDePagamentoChegamAoPedidoCertoNaSaga() {
    ligaPagamentos();
    Instant em = Instant.parse("2026-12-01T10:00:00Z");

    entrega(
        "pagamento-aprovado",
        PagamentoAprovado.newBuilder()
            .setEventId(UUID.randomUUID())
            .setTenantId("acme")
            .setOccurredAt(em)
            .setPagamentoId("pag-1")
            .setPedidoId("ped-1")
            .setValorCentavos(100)
            .setMoeda("BRL")
            .setChaveIdempotencia("k")
            .build());
    entrega(
        "pagamento-recusado",
        PagamentoRecusado.newBuilder()
            .setEventId(UUID.randomUUID())
            .setTenantId("acme")
            .setOccurredAt(em)
            .setPagamentoId("pag-2")
            .setPedidoId("ped-2")
            .setMotivo("sem saldo")
            .build());
    entrega(
        "pagamento-estornado",
        PagamentoEstornado.newBuilder()
            .setEventId(UUID.randomUUID())
            .setTenantId("acme")
            .setOccurredAt(em)
            .setPagamentoId("pag-3")
            .setPedidoId("ped-3")
            .setValorCentavos(100)
            .setMoeda("BRL")
            .build());

    verify(pedidos).confirmarPagamento("ped-1", "pag-1");
    verify(pedidos).recusarPagamento("ped-2", "sem saldo");
    verify(pedidos).registrarEstorno("ped-3", "pag-3");
  }
}
