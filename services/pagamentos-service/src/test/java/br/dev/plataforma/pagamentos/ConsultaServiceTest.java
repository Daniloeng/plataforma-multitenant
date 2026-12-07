package br.dev.plataforma.pagamentos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Só as regras das leituras: validação de parâmetros, paginação por cursor e o sinal de cada conta
 * no saldo. O banco é um dublê que devolve linhas prontas; se o filtro está certo (tenant, marca de
 * cancelamento, moeda) quem prova é o {@code PagamentosServiceIT}, contra um MongoDB de verdade.
 */
class ConsultaServiceTest {

  private static final TenantId TENANT = TenantId.of("acme");
  private static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");

  private final MongoOperations mongo = mock(MongoOperations.class);
  private final ConsultaService consultas = new ConsultaService(mongo);

  @ParameterizedTest
  @ValueSource(ints = {0, -1, 101})
  void limiteForaDeUmACemEhRejeitadoSemIrAoBanco(int limite) {
    assertThatThrownBy(() -> noTenant(() -> consultas.listar(null, null, null, limite)))
        .isInstanceOf(RequisicaoInvalida.class)
        .hasMessage("limite deve ficar entre 1 e 100.");
    assertThatThrownBy(() -> noTenant(() -> consultas.extrato(null, limite, "BRL")))
        .isInstanceOf(RequisicaoInvalida.class);
    verifyNoInteractions(mongo);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"brl", "BR", "BRLL", "", "R$1"})
  void moedaPrecisaSerIso4217EmMaiusculas(String moeda) {
    assertThatThrownBy(() -> noTenant(() -> consultas.extrato(null, 20, moeda)))
        .isInstanceOf(RequisicaoInvalida.class)
        .hasMessageContaining("ISO 4217");
    verifyNoInteractions(mongo);
  }

  @Test
  void cursorInvalidoEhRejeitadoSemIrAoBanco() {
    assertThatThrownBy(() -> noTenant(() -> consultas.listar(null, null, "@@@", 20)))
        .isInstanceOf(RequisicaoInvalida.class);
    verifyNoInteractions(mongo);
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 100})
  void limitesDaFaixaSaoAceitosEPedemUmItemAMaisParaSaberSeHaProximaPagina(int limite) {
    when(mongo.find(any(Query.class), eq(PagamentoDocument.class))).thenReturn(List.of());

    Views.PaginaPagamentos pagina = noTenant(() -> consultas.listar(null, null, "", limite));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(query.capture(), eq(PagamentoDocument.class));
    assertThat(query.getValue().getLimit()).isEqualTo(limite + 1);
    assertThat(query.getValue().getSortObject().toJson())
        .isEqualTo("{\"criadoEm\": -1, \"_id\": -1}");
    assertThat(pagina.itens()).isEmpty();
    assertThat(pagina.proximoCursor()).isNull();
  }

  @Test
  void comUmItemAMaisDevolveOLimiteECursorDoUltimoItemDaPagina() {
    when(mongo.find(any(Query.class), eq(PagamentoDocument.class))).thenReturn(pagamentos(3));

    Views.PaginaPagamentos pagina = noTenant(() -> consultas.listar(null, null, null, 2));

    assertThat(pagina.itens()).extracting(Views.PagamentoView::id).containsExactly("p0", "p1");
    assertThat(Cursor.decodificar(pagina.proximoCursor()))
        .isEqualTo(new Cursor(T0.minusSeconds(1), "p1"));
  }

  @Test
  void paginaExataNaoTemProximoCursor() {
    when(mongo.find(any(Query.class), eq(PagamentoDocument.class))).thenReturn(pagamentos(2));

    Views.PaginaPagamentos pagina = noTenant(() -> consultas.listar(null, null, null, 2));

    assertThat(pagina.itens()).hasSize(2);
    assertThat(pagina.proximoCursor()).isNull();
  }

  @Test
  void filtrosDaListagemEntramNaConsultaComOTenantEOCursor() {
    when(mongo.find(any(Query.class), eq(PagamentoDocument.class))).thenReturn(List.of());
    String cursor = new Cursor(T0, "p9").codificar();

    noTenant(() -> consultas.listar("ped-1", StatusPagamento.RECUSADO, cursor, 10));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(query.capture(), eq(PagamentoDocument.class));
    // toString: o enum StatusPagamento só vira BSON com o conversor do Spring Data.
    assertThat(query.getValue().getQueryObject().toString())
        .contains("tenantId=acme")
        .contains("pedidoId=ped-1")
        .contains("status=RECUSADO")
        .contains("$lt=p9");
  }

  @Test
  void obterPagamentoInexistenteLancaNaoEncontrado() {
    assertThatThrownBy(() -> noTenant(() -> consultas.obter("pag-9")))
        .isInstanceOf(NaoEncontrado.class)
        .hasMessageContaining("pag-9");
  }

  @Test
  void obterDevolveAViewDoPagamento() {
    PagamentoDocument doc = pagamentos(1).getFirst();
    when(mongo.findOne(any(Query.class), eq(PagamentoDocument.class))).thenReturn(doc);

    assertThat(noTenant(() -> consultas.obter("p0")).id()).isEqualTo("p0");
  }

  @Test
  void saldoSomaReceitaESubtraiEstornos() {
    when(mongo.aggregate(any(Aggregation.class), eq(Lancamento.class), eq(Document.class)))
        .thenReturn(
            new AggregationResults<>(
                List.of(
                    new Document("_id", "RECEITA_TENANT").append("total", 5_000L),
                    new Document("_id", "ESTORNOS").append("total", 1_500)),
                new Document()));
    when(mongo.find(any(Query.class), eq(Lancamento.class))).thenReturn(List.of());

    Views.Extrato extrato = noTenant(() -> consultas.extrato(null, 20, "USD"));

    assertThat(extrato.saldo()).isEqualTo(new Dinheiro(3_500L, "USD"));
    ArgumentCaptor<Aggregation> agg = ArgumentCaptor.forClass(Aggregation.class);
    verify(mongo).aggregate(agg.capture(), eq(Lancamento.class), eq(Document.class));
    assertThat(agg.getValue().toString()).contains("\"acme\"").contains("\"USD\"");
  }

  @Test
  void extratoSemLancamentosTemSaldoZeroEPaginaPorDataDaPartida() {
    when(mongo.aggregate(any(Aggregation.class), eq(Lancamento.class), eq(Document.class)))
        .thenReturn(new AggregationResults<>(List.of(), new Document()));
    Lancamento l =
        new Lancamento(
            "l1",
            "p0",
            "ped-0",
            Lancamento.Conta.CAIXA_GATEWAY,
            Lancamento.Natureza.DEBITO,
            10L,
            "BRL",
            T0);
    Lancamento l2 =
        new Lancamento(
            "l0",
            "p0",
            "ped-0",
            Lancamento.Conta.RECEITA_TENANT,
            Lancamento.Natureza.CREDITO,
            10L,
            "BRL",
            T0);
    when(mongo.find(any(Query.class), eq(Lancamento.class))).thenReturn(List.of(l, l2));

    Views.Extrato extrato = noTenant(() -> consultas.extrato(null, 1, "BRL"));

    assertThat(extrato.saldo()).isEqualTo(new Dinheiro(0, "BRL"));
    assertThat(extrato.itens()).extracting(Views.LancamentoView::id).containsExactly("l1");
    assertThat(Cursor.decodificar(extrato.proximoCursor())).isEqualTo(new Cursor(T0, "l1"));
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(query.capture(), eq(Lancamento.class));
    assertThat(query.getValue().getSortObject().toJson())
        .isEqualTo("{\"ocorridoEm\": -1, \"_id\": -1}");
  }

  // ---- apoio ----

  /** Pagamentos aprovados do mais recente (p0) ao mais antigo, um segundo de distância. */
  private static List<PagamentoDocument> pagamentos(int n) {
    return IntStream.range(0, n)
        .mapToObj(
            i -> {
              PagamentoDocument d = PagamentoDocument.novo("p" + i);
              d.cobrar(
                  "ped-" + i,
                  "cli-1",
                  100L,
                  "BRL",
                  new GatewayPagamento.Resultado(true, null),
                  T0.minusSeconds(i));
              return d;
            })
        .toList();
  }

  private static <T> T noTenant(Supplier<T> acao) {
    return TenantContext.callAsUnchecked(TENANT, acao);
  }
}
