package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.dev.plataforma.core.IsolationLevel;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.isolation.TenantPlacement;
import br.dev.plataforma.spring.isolation.TenantPlacements;
import br.dev.plataforma.spring.tenancy.TenantContext;
import br.dev.plataforma.spring.web.Caller;
import br.dev.plataforma.spring.web.ForbiddenException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Controllers: quem pode o quê e como o resultado vira resposta HTTP. */
class PedidoControllerTest {

  private static final Caller COMPRADOR = new Caller("bruno", Set.of(Caller.COMPRADOR), "cli-1");
  private static final Caller GESTOR = new Caller("ana", Set.of(Caller.GESTOR), null);

  private final PedidoService service = mock(PedidoService.class);
  private final LinhaDoTempo linha = mock(LinhaDoTempo.class);
  private final PedidoController controller = new PedidoController(service, linha);
  private final NovoPedido corpo = new NovoPedido(List.of(new NovoPedido.Item("p1", 1)));

  private static PedidoView view(String id) {
    PedidoDocument doc =
        new PedidoDocument(
            id,
            "cli-1",
            "chave-0001",
            "h",
            List.of(),
            0,
            "BRL",
            Instant.parse("2026-12-01T10:00:00Z"));
    return PedidoView.of(doc);
  }

  @Test
  void pedidoNovoDa201ComLocation() {
    when(service.criar("cli-1", "chave-0001", corpo))
        .thenReturn(new PedidoView.Criacao(view("ped-1"), false));

    ResponseEntity<PedidoView> resposta = controller.criar(COMPRADOR, "chave-0001", corpo);

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(resposta.getHeaders().getLocation()).isEqualTo(URI.create("/api/v1/pedidos/ped-1"));
    assertThat(resposta.getHeaders().containsKey("Idempotent-Replayed")).isFalse();
    assertThat(resposta.getBody().id()).isEqualTo("ped-1");
  }

  @Test
  void repeticaoComAMesmaChaveDa200ComIdempotentReplayed() {
    when(service.criar("cli-1", "chave-0001", corpo))
        .thenReturn(new PedidoView.Criacao(view("ped-1"), true));

    ResponseEntity<PedidoView> resposta = controller.criar(COMPRADOR, "chave-0001", corpo);

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(resposta.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
    assertThat(resposta.getBody().id()).isEqualTo("ped-1");
  }

  @Test
  void soCompradorLigadoAUmClienteCriaPedido() {
    assertThatThrownBy(() -> controller.criar(GESTOR, "chave-0001", corpo))
        .isInstanceOf(ForbiddenException.class);
    Caller semCliente = new Caller("x", Set.of(Caller.COMPRADOR), null);
    assertThatThrownBy(() -> controller.criar(semCliente, "chave-0001", corpo))
        .isInstanceOf(ForbiddenException.class)
        .hasMessageContaining("cliente_id");
    verifyNoInteractions(service);
  }

  @Test
  void gestorComClienteNaClaimAindaNaoCriaPedido() {
    Caller gestorComCliente = new Caller("ana", Set.of(Caller.GESTOR), "cli-1");
    assertThatThrownBy(() -> controller.criar(gestorComCliente, "chave-0001", corpo))
        .isInstanceOf(ForbiddenException.class);
    verifyNoInteractions(service);
  }

  @Test
  void respostasDeLeituraECancelamentoSaoAsDoServico() {
    PedidoView pedido = view("ped-1");
    PedidoView.Pagina pagina = new PedidoView.Pagina(List.of(pedido), null);
    when(service.listar("cli-1", null, null, 20)).thenReturn(pagina);
    when(service.obter("ped-1", "cli-1")).thenReturn(pedido);
    when(service.cancelar("ped-1", "cli-1")).thenReturn(pedido);

    assertThat(controller.listar(COMPRADOR, null, null, 20)).isSameAs(pagina);
    assertThat(controller.obter(COMPRADOR, "ped-1")).isSameAs(pedido);
    assertThat(controller.cancelar(COMPRADOR, "ped-1")).isSameAs(pedido);
  }

  @Test
  void compradorListaObtemECancelaSoNoEscopoDoProprioCliente() {
    controller.listar(COMPRADOR, StatusPedido.PENDENTE, "c", 5);
    controller.obter(COMPRADOR, "ped-1");
    controller.cancelar(COMPRADOR, "ped-1");

    verify(service).listar("cli-1", StatusPedido.PENDENTE, "c", 5);
    verify(service).obter("ped-1", "cli-1");
    verify(service).cancelar("ped-1", "cli-1");
  }

  @Test
  void gestorListaObtemECancelaNoTenantInteiro() {
    controller.listar(GESTOR, null, null, 20);
    controller.obter(GESTOR, "ped-1");
    controller.cancelar(GESTOR, "ped-1");

    verify(service).listar(null, null, null, 20);
    verify(service).obter("ped-1", null);
    verify(service).cancelar("ped-1", null);
  }

  @Test
  void semPapelNaoLeNemCancela() {
    Caller ninguem = new Caller("x", Set.of(), "cli-1");
    assertThatThrownBy(() -> controller.obter(ninguem, "ped-1"))
        .isInstanceOf(ForbiddenException.class);
    assertThatThrownBy(() -> controller.cancelar(ninguem, "ped-1"))
        .isInstanceOf(ForbiddenException.class);
    assertThatThrownBy(() -> controller.listar(ninguem, null, null, 20))
        .isInstanceOf(ForbiddenException.class);
    verifyNoInteractions(service);
  }

  @Test
  @SuppressWarnings("unchecked")
  void linhaDoTempoAbreNoTenantDoContextoComAsRegrasDeAcessoDoCliente() {
    SseEmitter emitter = new SseEmitter();
    when(linha.abrir(anyString(), anyString(), anyBoolean(), any())).thenReturn(emitter);

    SseEmitter doComprador =
        TenantContext.callAsUnchecked(
            TenantId.of("acme"), () -> controller.acompanhar(COMPRADOR, "ped-1"));
    TenantContext.callAsUnchecked(
        TenantId.of("acme"), () -> controller.acompanhar(GESTOR, "ped-2"));

    assertThat(doComprador).isSameAs(emitter);
    ArgumentCaptor<Supplier<PedidoDocument>> leitura = ArgumentCaptor.forClass(Supplier.class);
    verify(linha).abrir(eq("acme"), eq("ped-1"), eq(false), leitura.capture());
    verify(linha).abrir(eq("acme"), eq("ped-2"), eq(true), any());
    PedidoDocument doc =
        new PedidoDocument("ped-1", "cli-1", "chave-0001", "h", List.of(), 0, "BRL", Instant.EPOCH);
    when(service.documento("ped-1", "cli-1")).thenReturn(doc);
    assertThat(leitura.getValue().get()).isSameAs(doc);
  }

  // ---------------------------------------------------------------- isolamento

  private final TenantPlacements placements = mock(TenantPlacements.class);
  private final IsolamentoController isolamento = new IsolamentoController(placements);

  private static TenantPlacement colocacao(TenantPlacement.Status status, Instant migradoEm) {
    return new TenantPlacement(
        TenantId.of("acme"),
        IsolationLevel.BRIDGE,
        "pedidos_t_acme",
        status,
        migradoEm,
        null,
        null,
        0,
        1);
  }

  @Test
  void gestorVeONivelEADatabaseDoProprioTenant() {
    Instant em = Instant.parse("2026-12-01T10:00:00Z");
    when(placements.of(TenantId.of("acme")))
        .thenReturn(colocacao(TenantPlacement.Status.READY, em));

    IsolamentoController.Isolamento resposta =
        TenantContext.callAsUnchecked(TenantId.of("acme"), () -> isolamento.isolamento(GESTOR));

    assertThat(resposta)
        .isEqualTo(
            new IsolamentoController.Isolamento("acme", "BRIDGE", "pedidos_t_acme", "PRONTO", em));
  }

  @Test
  void tenantMigrandoApareceComoMigrando() {
    when(placements.of(TenantId.of("acme")))
        .thenReturn(colocacao(TenantPlacement.Status.MIGRATING, null));
    Caller admin = new Caller("root", Set.of(Caller.ADMIN), null);

    IsolamentoController.Isolamento resposta =
        TenantContext.callAsUnchecked(TenantId.of("acme"), () -> isolamento.isolamento(admin));

    assertThat(resposta.situacao()).isEqualTo("MIGRANDO");
  }

  @Test
  void compradorNaoVeOIsolamento() {
    assertThatThrownBy(
            () ->
                TenantContext.callAsUnchecked(
                    TenantId.of("acme"), () -> isolamento.isolamento(COMPRADOR)))
        .isInstanceOf(ForbiddenException.class);
    verifyNoInteractions(placements);
  }
}
