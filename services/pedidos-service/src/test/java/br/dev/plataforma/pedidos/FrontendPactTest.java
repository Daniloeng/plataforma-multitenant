package br.dev.plataforma.pedidos;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Consumer;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring6.Spring6MockMvcTestTarget;
import br.dev.plataforma.contracttesting.ProvedorHttp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Verifica o pact que o frontend gravou para Pedidos (pacts/frontend-pedidos-service.json): os
 * controllers de verdade, com o serviço dublê preparado por estado (ADR-0019). O comprador {@code
 * bruno} chega pelo gateway simulado com o cliente {@code cli-bruno}.
 */
@Provider("pedidos-service")
@Consumer("frontend")
@PactFolder("../../pacts")
class FrontendPactTest {

  static final Instant EM = Instant.parse("2026-11-26T09:00:00Z");
  static final String DIPIRONA = "prd-farmaceutica-boa-saude-001";
  static final String PENDENTE = "ped-farmaceutica-0008";

  final PedidoService service = mock(PedidoService.class);

  /** Pedido de 2 caixas de dipirona do cliente cli-bruno, como o serviço devolveria. */
  static PedidoView pedido(String id, boolean cancelado) {
    PedidoDocument doc =
        new PedidoDocument(
            id,
            "cli-bruno",
            "pact-chave-0001",
            "hash",
            List.of(new PedidoDocument.Item(DIPIRONA, "DIP-500-CX10", "Dipirona 500 mg", 2, 22450)),
            44900,
            "BRL",
            EM);
    if (cancelado) {
      doc.cancelar(MotivoCancelamento.SOLICITADO_PELO_CLIENTE, EM.plusSeconds(60));
    }
    return PedidoView.of(doc);
  }

  @BeforeEach
  void alvo(PactVerificationContext context) {
    Spring6MockMvcTestTarget alvo = new Spring6MockMvcTestTarget();
    alvo.setMockMvc(
        ProvedorHttp.mockMvc(
            List.of(new PedidoController(service, mock(LinhaDoTempo.class))),
            List.of(new ApiErrors()),
            List.of()));
    context.setTarget(alvo);
    when(service.obter(eq("ped-inexistente"), any()))
        .thenThrow(new PedidosExceptions.NaoEncontrado("ped-inexistente"));
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaInteracao(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @State("o produto prd-farmaceutica-boa-saude-001 está ativo no catálogo local")
  void produtoAtivo() {
    when(service.criar(eq("cli-bruno"), eq("pact-chave-0001"), any()))
        .thenReturn(new PedidoView.Criacao(pedido("ped-novo", false), false));
  }

  @State("o pedido ped-farmaceutica-0008 do cliente cli-bruno está pendente")
  void pedidoPendente() {
    when(service.listar(eq("cli-bruno"), isNull(), isNull(), anyInt()))
        .thenReturn(new PedidoView.Pagina(List.of(pedido(PENDENTE, false)), null));
    when(service.obter(PENDENTE, "cli-bruno")).thenReturn(pedido(PENDENTE, false));
    when(service.cancelar(PENDENTE, "cli-bruno")).thenReturn(pedido(PENDENTE, true));
  }
}
