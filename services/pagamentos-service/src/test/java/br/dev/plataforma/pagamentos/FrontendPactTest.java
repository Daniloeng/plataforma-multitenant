package br.dev.plataforma.pagamentos;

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
 * Verifica o pact que o frontend gravou para Pagamentos (pacts/frontend-pagamentos-service.json):
 * os controllers de verdade, com a consulta dublê preparada por estado (ADR-0019). A gestora {@code
 * ana} chega pelo gateway simulado.
 */
@Provider("pagamentos-service")
@Consumer("frontend")
@PactFolder("../../pacts")
class FrontendPactTest {

  static final Instant EM = Instant.parse("2026-11-25T18:00:01.200Z");
  static final String PAGAMENTO = "pag-distribuidora-0004";
  static final String PEDIDO = "ped-distribuidora-0004";

  final ConsultaService consultas = mock(ConsultaService.class);

  @BeforeEach
  void alvo(PactVerificationContext context) {
    Spring6MockMvcTestTarget alvo = new Spring6MockMvcTestTarget();
    alvo.setMockMvc(
        ProvedorHttp.mockMvc(
            List.of(new PagamentoController(consultas)), List.of(new ApiErrors()), List.of()));
    context.setTarget(alvo);
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verificaInteracao(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @State("o pagamento pag-distribuidora-0004 do pedido ped-distribuidora-0004 foi aprovado")
  void pagamentoAprovado() {
    Dinheiro valor = new Dinheiro(231820L, "BRL");
    Views.PagamentoView pagamento =
        new Views.PagamentoView(
            PAGAMENTO,
            PEDIDO,
            "cli-mercado-bom-preco",
            StatusPagamento.APROVADO,
            valor,
            null,
            EM,
            EM);
    when(consultas.listar(isNull(), isNull(), isNull(), anyInt()))
        .thenReturn(new Views.PaginaPagamentos(List.of(pagamento), null));
    when(consultas.obter(PAGAMENTO)).thenReturn(pagamento);
    when(consultas.extrato(isNull(), anyInt(), eq(ConsultaService.MOEDA_PADRAO)))
        .thenReturn(
            new Views.Extrato(
                List.of(
                    new Views.LancamentoView(
                        "lan-1",
                        PAGAMENTO,
                        PEDIDO,
                        Lancamento.Conta.CAIXA_GATEWAY,
                        Lancamento.Natureza.DEBITO,
                        valor,
                        EM),
                    new Views.LancamentoView(
                        "lan-2",
                        PAGAMENTO,
                        PEDIDO,
                        Lancamento.Conta.RECEITA_TENANT,
                        Lancamento.Natureza.CREDITO,
                        valor,
                        EM)),
                valor,
                null));
  }
}
