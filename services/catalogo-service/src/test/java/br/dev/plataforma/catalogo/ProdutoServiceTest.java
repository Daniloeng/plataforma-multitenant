package br.dev.plataforma.catalogo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.dev.plataforma.contracts.catalogo.PrecoAlterado;
import br.dev.plataforma.contracts.catalogo.ProdutoAlterado;
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.outbox.Outbox;
import br.dev.plataforma.spring.tenancy.MissingTenantException;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Regras do catálogo, sem banco: o MongoDB e o outbox são dublês, e o teste confere o que é gravado
 * e publicado. Se a consulta acha o documento certo no MongoDB fica com o {@code
 * CatalogoServiceIT}.
 */
class ProdutoServiceTest {

  static final String TENANT = "loja-a";
  // Relógio com nanossegundos: o serviço trunca para milissegundos (o MongoDB só guarda ms).
  static final Instant AGORA_COM_NANOS = Instant.parse("2026-12-07T10:00:00.123456789Z");
  static final Instant AGORA = Instant.parse("2026-12-07T10:00:00.123Z");
  static final Instant ONTEM = Instant.parse("2026-12-06T10:00:00Z");

  MongoOperations mongo;
  Outbox outbox;
  ProdutoService service;

  @BeforeEach
  void preparar() {
    mongo = mock(MongoOperations.class);
    outbox = mock(Outbox.class);
    service =
        new ProdutoService(
            mongo,
            outbox,
            Clock.fixed(AGORA_COM_NANOS, ZoneOffset.UTC),
            new CatalogoProperties(Map.of(Plano.GRATUITO, 3)));
    // O insert de verdade preenche o tenantId pelo callback do TenantOwned; aqui o dublê imita.
    when(mongo.insert(any(ProdutoDocument.class)))
        .thenAnswer(
            i -> {
              ProdutoDocument d = i.getArgument(0);
              d.setTenantId(TENANT);
              return d;
            });
    when(mongo.save(any(ProdutoDocument.class))).thenAnswer(i -> i.getArgument(0));
  }

  static <T> T comoTenant(Supplier<T> acao) {
    return TenantContext.callAsUnchecked(new TenantId(TENANT), acao);
  }

  void tenantLocal(Plano plano, boolean ativo) {
    when(mongo.findOne(any(Query.class), eq(TenantPlano.class)))
        .thenReturn(new TenantPlano(TENANT, plano, ativo, 1));
  }

  void produtosNoTenant(long quantidade) {
    when(mongo.count(any(Query.class), eq(ProdutoDocument.class))).thenReturn(quantidade);
  }

  ProdutoDocument produtoExistente(String nome, boolean ativo, long centavos) {
    ProdutoDocument doc = new ProdutoDocument("p1", "SKU-1", nome, centavos, "BRL", ONTEM);
    doc.setTenantId(TENANT);
    if (!ativo) {
      doc.alterar(null, false, ONTEM);
    }
    ReflectionTestUtils.setField(doc, "version", 4L);
    when(mongo.findOne(any(Query.class), eq(ProdutoDocument.class))).thenReturn(doc);
    return doc;
  }

  List<SpecificRecord> eventosPublicados(int quantidade) {
    ArgumentCaptor<SpecificRecord> eventos = ArgumentCaptor.forClass(SpecificRecord.class);
    verify(outbox, times(quantidade)).append(eventos.capture(), anyString());
    return eventos.getAllValues();
  }

  static String json(Query q) {
    return q.getQueryObject().toJson();
  }

  // ---------------------------------------------------------------- criar

  @Test
  void criarGravaProdutoAtivoComNomeSemEspacosEPrecoEmCentavos() {
    tenantLocal(Plano.GRATUITO, true);
    produtosNoTenant(0);

    ProdutoView criado =
        comoTenant(
            () -> service.criar(new NovoProduto("SKU-1", "  Café  ", new Dinheiro(1990L, "BRL"))));

    ArgumentCaptor<ProdutoDocument> gravado = ArgumentCaptor.forClass(ProdutoDocument.class);
    verify(mongo).insert(gravado.capture());
    ProdutoDocument doc = gravado.getValue();
    assertThat(doc.getId()).isNotBlank();
    assertThat(doc.getSku()).isEqualTo("SKU-1");
    assertThat(doc.getNome()).isEqualTo("Café");
    assertThat(doc.getPrecoCentavos()).isEqualTo(1990);
    assertThat(doc.getMoeda()).isEqualTo("BRL");
    assertThat(doc.isAtivo()).isTrue();
    assertThat(doc.getCriadoEm()).isEqualTo(AGORA);
    assertThat(doc.getAtualizadoEm()).isEqualTo(AGORA);
    assertThat(criado)
        .isEqualTo(
            new ProdutoView(
                doc.getId(), "SKU-1", "Café", new Dinheiro(1990L, "BRL"), true, AGORA, AGORA));
  }

  @Test
  void criarPublicaProdutoAlteradoEPrecoAlteradoComOIdDoProdutoComoAgregado() {
    tenantLocal(Plano.GRATUITO, true);
    produtosNoTenant(0);

    ProdutoView criado =
        comoTenant(
            () -> service.criar(new NovoProduto("SKU-1", "Café", new Dinheiro(1990L, "USD"))));

    verify(outbox, times(2)).append(any(), eq(criado.id()));
    List<SpecificRecord> eventos = eventosPublicados(2);
    ProdutoAlterado produto = (ProdutoAlterado) eventos.get(0);
    assertThat(produto.getTenantId()).isEqualTo(TENANT);
    assertThat(produto.getProdutoId()).isEqualTo(criado.id());
    assertThat(produto.getSku()).isEqualTo("SKU-1");
    assertThat(produto.getNome()).isEqualTo("Café");
    assertThat(produto.getAtivo()).isTrue();
    assertThat(produto.getOccurredAt()).isEqualTo(AGORA);
    assertThat(produto.getVersao()).as("documento novo ainda sem @Version").isZero();
    assertThat(produto.getEventId()).isNotNull();

    PrecoAlterado preco = (PrecoAlterado) eventos.get(1);
    assertThat(preco.getTenantId()).isEqualTo(TENANT);
    assertThat(preco.getProdutoId()).isEqualTo(criado.id());
    assertThat(preco.getSku()).isEqualTo("SKU-1");
    assertThat(preco.getPrecoCentavos()).isEqualTo(1990);
    assertThat(preco.getMoeda()).isEqualTo("USD");
    assertThat(preco.getOccurredAt()).isEqualTo(AGORA);
    assertThat(preco.getVersao()).isZero();
    assertThat(preco.getEventId()).isNotEqualTo(produto.getEventId());
  }

  @Test
  void criarConsultaSkuEContagemSoNoTenantDoContexto() {
    tenantLocal(Plano.GRATUITO, true);
    produtosNoTenant(0);

    comoTenant(() -> service.criar(new NovoProduto("SKU-9", "Chá", new Dinheiro(100L, null))));

    ArgumentCaptor<Query> existe = ArgumentCaptor.forClass(Query.class);
    verify(mongo).exists(existe.capture(), eq(ProdutoDocument.class));
    assertThat(json(existe.getValue())).contains("\"tenantId\": \"loja-a\"").contains("SKU-9");
    ArgumentCaptor<Query> contagem = ArgumentCaptor.forClass(Query.class);
    verify(mongo).count(contagem.capture(), eq(ProdutoDocument.class));
    assertThat(json(contagem.getValue())).contains("\"tenantId\": \"loja-a\"");
  }

  @Test
  void criarSemTenantNoContextoFalhaSemTocarNoBanco() {
    assertThatThrownBy(
            () -> service.criar(new NovoProduto("SKU-1", "Café", new Dinheiro(1L, "BRL"))))
        .isInstanceOf(MissingTenantException.class);
    verify(mongo, never()).insert(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  @Test
  void skuRepetidoNoTenantDa409SemGravarNemPublicar() {
    tenantLocal(Plano.GRATUITO, true);
    when(mongo.exists(any(Query.class), eq(ProdutoDocument.class))).thenReturn(true);

    assertThatThrownBy(
            () ->
                comoTenant(
                    () -> service.criar(new NovoProduto("SKU-1", "Café", new Dinheiro(1L, null)))))
        .isInstanceOf(CatalogoExceptions.SkuDuplicado.class)
        .hasMessageContaining("SKU-1");
    verify(mongo, never()).insert(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  @Test
  void ultimaVagaDoPlanoAindaAceitaProduto() {
    tenantLocal(Plano.GRATUITO, true);
    produtosNoTenant(2); // limite configurado: 3

    comoTenant(() -> service.criar(new NovoProduto("SKU-3", "Café", new Dinheiro(1L, null))));

    verify(mongo).insert(any(ProdutoDocument.class));
  }

  @Test
  void planoCheioRecusaProdutoNovoInformandoPlanoELimite() {
    tenantLocal(Plano.GRATUITO, true);
    produtosNoTenant(3);

    assertThatThrownBy(
            () ->
                comoTenant(
                    () -> service.criar(new NovoProduto("SKU-4", "Café", new Dinheiro(1L, null)))))
        .isInstanceOf(CatalogoExceptions.LimiteDoPlano.class)
        .hasMessageContaining("GRATUITO")
        .hasMessageContaining("até 3 produtos");
    verify(mongo, never()).insert(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  @Test
  void limiteSegueOPlanoDaCopiaLocalDoTenant() {
    tenantLocal(Plano.PROFISSIONAL, true);
    produtosNoTenant(3); // cheio no GRATUITO (3), folgado no PROFISSIONAL (500)

    comoTenant(() -> service.criar(new NovoProduto("SKU-4", "Café", new Dinheiro(1L, null))));

    verify(mongo).insert(any(ProdutoDocument.class));
  }

  @Test
  void tenantAindaDesconhecidoCriaComOLimiteDoPlanoGratuito() {
    produtosNoTenant(3); // sem cópia local: vale o GRATUITO (3)

    assertThatThrownBy(
            () ->
                comoTenant(
                    () -> service.criar(new NovoProduto("SKU-4", "Café", new Dinheiro(1L, null)))))
        .isInstanceOf(CatalogoExceptions.LimiteDoPlano.class);
    assertThat(ProdutoService.planoDe(null)).isEqualTo(Plano.GRATUITO);
    assertThat(ProdutoService.planoDe(new TenantPlano(TENANT, Plano.EMPRESARIAL, true, 1)))
        .isEqualTo(Plano.EMPRESARIAL);
  }

  @Test
  void tenantSuspensoNaoCriaProduto() {
    tenantLocal(Plano.EMPRESARIAL, false);

    assertThatThrownBy(
            () ->
                comoTenant(
                    () -> service.criar(new NovoProduto("SKU-1", "Café", new Dinheiro(1L, null)))))
        .isInstanceOf(CatalogoExceptions.TenantSuspenso.class);
    verify(mongo, never()).insert(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  @Test
  void nomeComMenosDeDoisCaracteresAlemDeEspacosE400() {
    tenantLocal(Plano.GRATUITO, true);

    assertThatThrownBy(
            () ->
                comoTenant(
                    () -> service.criar(new NovoProduto("SKU-1", "  a  ", new Dinheiro(1L, null)))))
        .isInstanceOf(CatalogoExceptions.RequisicaoInvalida.class)
        .hasMessageContaining("2 caracteres");
    verify(mongo, never()).insert(any(ProdutoDocument.class));
  }

  @Test
  void nomeComExatamenteDoisCaracteresEAceito() {
    tenantLocal(Plano.GRATUITO, true);
    produtosNoTenant(0);

    ProdutoView criado =
        comoTenant(() -> service.criar(new NovoProduto("SKU-1", " Té ", new Dinheiro(1L, null))));

    assertThat(criado.nome()).isEqualTo("Té");
  }

  // ---------------------------------------------------------------- alterar

  @Test
  void patchVazioE400SemConsultarOBanco() {
    assertThatThrownBy(
            () -> comoTenant(() -> service.alterar("p1", new AlteracaoProduto(null, null))))
        .isInstanceOf(CatalogoExceptions.RequisicaoInvalida.class)
        .hasMessage("Informe nome ou ativo.");
    verify(mongo, never()).findOne(any(Query.class), any());
  }

  @Test
  void alterarNomeGravaEPublicaSoProdutoAlteradoComAVersaoDoDocumento() {
    tenantLocal(Plano.GRATUITO, true);
    produtoExistente("Café", true, 1990);

    ProdutoView alterado =
        comoTenant(() -> service.alterar("p1", new AlteracaoProduto("  Café especial ", null)));

    assertThat(alterado.nome()).isEqualTo("Café especial");
    assertThat(alterado.atualizadoEm()).isEqualTo(AGORA);
    verify(mongo).save(any(ProdutoDocument.class));
    ProdutoAlterado evento = (ProdutoAlterado) eventosPublicados(1).getFirst();
    assertThat(evento.getNome()).isEqualTo("Café especial");
    assertThat(evento.getAtivo()).isTrue();
    assertThat(evento.getVersao()).isEqualTo(4);
    assertThat(evento.getOccurredAt()).isEqualTo(AGORA);
  }

  @Test
  void desativarProdutoPublicaProdutoAlteradoInativo() {
    tenantLocal(Plano.GRATUITO, true);
    produtoExistente("Café", true, 1990);

    ProdutoView alterado =
        comoTenant(() -> service.alterar("p1", new AlteracaoProduto(null, false)));

    assertThat(alterado.ativo()).isFalse();
    assertThat(alterado.nome()).isEqualTo("Café");
    assertThat(((ProdutoAlterado) eventosPublicados(1).getFirst()).getAtivo()).isFalse();
  }

  @Test
  void patchSemMudancaDeFatoNaoGravaNemPublica() {
    tenantLocal(Plano.GRATUITO, true);
    produtoExistente("Café", true, 1990);

    ProdutoView igual = comoTenant(() -> service.alterar("p1", new AlteracaoProduto("Café", true)));

    assertThat(igual.nome()).isEqualTo("Café");
    assertThat(igual.atualizadoEm()).isEqualTo(ONTEM);
    verify(mongo, never()).save(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  @Test
  void alterarComNomeCurtoE400SemGravar() {
    tenantLocal(Plano.GRATUITO, true);
    produtoExistente("Café", true, 1990);

    assertThatThrownBy(
            () -> comoTenant(() -> service.alterar("p1", new AlteracaoProduto(" x ", null))))
        .isInstanceOf(CatalogoExceptions.RequisicaoInvalida.class);
    verify(mongo, never()).save(any(ProdutoDocument.class));
  }

  @Test
  void tenantSuspensoNaoAlteraProduto() {
    tenantLocal(Plano.GRATUITO, false);
    produtoExistente("Café", true, 1990);

    assertThatThrownBy(
            () -> comoTenant(() -> service.alterar("p1", new AlteracaoProduto("Chá", null))))
        .isInstanceOf(CatalogoExceptions.TenantSuspenso.class);
    verify(mongo, never()).save(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  @Test
  void alterarProdutoQueNaoEstaNoTenantE404() {
    tenantLocal(Plano.GRATUITO, true);

    assertThatThrownBy(
            () -> comoTenant(() -> service.alterar("de-outro", new AlteracaoProduto("Chá", null))))
        .isInstanceOf(CatalogoExceptions.NaoEncontrado.class)
        .hasMessageContaining("de-outro");
  }

  @Test
  void gestorAlteraProdutoInativo() {
    tenantLocal(Plano.GRATUITO, true);
    produtoExistente("Café", false, 1990);

    comoTenant(() -> service.alterar("p1", new AlteracaoProduto(null, true)));

    ArgumentCaptor<Query> busca = ArgumentCaptor.forClass(Query.class);
    verify(mongo).findOne(busca.capture(), eq(ProdutoDocument.class));
    assertThat(json(busca.getValue())).contains("\"tenantId\": \"loja-a\"").doesNotContain("ativo");
  }

  // ---------------------------------------------------------------- alterarPreco

  @Test
  void novoPrecoGravaEPublicaSoPrecoAlterado() {
    tenantLocal(Plano.GRATUITO, true);
    produtoExistente("Café", true, 1990);

    ProdutoView alterado = comoTenant(() -> service.alterarPreco("p1", new Dinheiro(2490L, null)));

    assertThat(alterado.preco()).isEqualTo(new Dinheiro(2490L, "BRL"));
    assertThat(alterado.atualizadoEm()).isEqualTo(AGORA);
    verify(mongo).save(any(ProdutoDocument.class));
    PrecoAlterado evento = (PrecoAlterado) eventosPublicados(1).getFirst();
    assertThat(evento.getPrecoCentavos()).isEqualTo(2490);
    assertThat(evento.getMoeda()).isEqualTo("BRL");
    assertThat(evento.getVersao()).isEqualTo(4);
    assertThat(evento.getProdutoId()).isEqualTo("p1");
  }

  @Test
  void mesmoPrecoNaoGravaNemPublica() {
    tenantLocal(Plano.GRATUITO, true);
    produtoExistente("Café", true, 1990);

    ProdutoView igual = comoTenant(() -> service.alterarPreco("p1", new Dinheiro(1990L, "BRL")));

    assertThat(igual.preco().centavos()).isEqualTo(1990);
    verify(mongo, never()).save(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  @Test
  void tenantSuspensoNaoAlteraPreco() {
    tenantLocal(Plano.GRATUITO, false);
    produtoExistente("Café", true, 1990);

    assertThatThrownBy(() -> comoTenant(() -> service.alterarPreco("p1", new Dinheiro(1L, null))))
        .isInstanceOf(CatalogoExceptions.TenantSuspenso.class);
    verify(mongo, never()).save(any(ProdutoDocument.class));
    verify(outbox, never()).append(any(), anyString());
  }

  // ---------------------------------------------------------------- obter

  @Test
  void compradorSoEnxergaProdutoAtivo() {
    produtoExistente("Café", true, 1990);

    ProdutoView visto = comoTenant(() -> service.obter("p1", false));

    assertThat(visto.id()).isEqualTo("p1");
    ArgumentCaptor<Query> busca = ArgumentCaptor.forClass(Query.class);
    verify(mongo).findOne(busca.capture(), eq(ProdutoDocument.class));
    assertThat(json(busca.getValue()))
        .contains("\"tenantId\": \"loja-a\"")
        .contains("\"ativo\": true");
  }

  @Test
  void obterProdutoInexistenteE404() {
    assertThatThrownBy(() -> comoTenant(() -> service.obter("nada", true)))
        .isInstanceOf(CatalogoExceptions.NaoEncontrado.class);
  }

  // ---------------------------------------------------------------- listar

  List<ProdutoDocument> docs(int quantidade) {
    return IntStream.rangeClosed(1, quantidade)
        .mapToObj(i -> new ProdutoDocument("p" + i, "SKU-" + i, "Produto " + i, i, "BRL", ONTEM))
        .toList();
  }

  @Test
  void limiteDaPaginaFicaEntre1E100() {
    when(mongo.find(any(Query.class), eq(ProdutoDocument.class))).thenReturn(List.of());
    for (int invalido : new int[] {0, 101}) {
      assertThatThrownBy(() -> comoTenant(() -> service.listar(null, null, null, invalido)))
          .isInstanceOf(CatalogoExceptions.RequisicaoInvalida.class)
          .hasMessageContaining("entre 1 e 100");
    }
    assertThat(comoTenant(() -> service.listar(null, null, null, 1)).itens()).isEmpty();
    assertThat(comoTenant(() -> service.listar(null, null, null, 100)).itens()).isEmpty();
  }

  @Test
  void buscaAceitaAte100Caracteres() {
    when(mongo.find(any(Query.class), eq(ProdutoDocument.class))).thenReturn(List.of());
    assertThat(comoTenant(() -> service.listar("a".repeat(100), null, null, 10)).itens()).isEmpty();
    assertThatThrownBy(() -> comoTenant(() -> service.listar("a".repeat(101), null, null, 10)))
        .isInstanceOf(CatalogoExceptions.RequisicaoInvalida.class)
        .hasMessageContaining("100 caracteres");
  }

  @Test
  void paginaCheiaDevolveCursorDoUltimoSkuEInformaPlanoEUso() {
    tenantLocal(Plano.PROFISSIONAL, true);
    // O serviço pede limite + 1 para saber se há mais.
    when(mongo.find(any(Query.class), eq(ProdutoDocument.class))).thenReturn(docs(3));
    when(mongo.count(any(Query.class), eq(ProdutoDocument.class))).thenReturn(7L, 9L);

    ProdutoView.Pagina pagina = comoTenant(() -> service.listar(null, null, null, 2));

    assertThat(pagina.itens()).extracting(ProdutoView::sku).containsExactly("SKU-1", "SKU-2");
    assertThat(ProdutoService.decodificarCursor(pagina.proximoCursor())).isEqualTo("SKU-2");
    assertThat(pagina.total()).isEqualTo(7);
    assertThat(pagina.usados()).isEqualTo(9);
    assertThat(pagina.plano()).isEqualTo(Plano.PROFISSIONAL);
    assertThat(pagina.limitePlano()).isEqualTo(500);
    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(consulta.capture(), eq(ProdutoDocument.class));
    assertThat(consulta.getValue().getLimit()).isEqualTo(3);
    assertThat(consulta.getValue().getSortObject().toJson()).contains("\"sku\": 1");
    assertThat(json(consulta.getValue())).contains("\"tenantId\": \"loja-a\"");
  }

  @Test
  void ultimaPaginaNaoTemCursor() {
    when(mongo.find(any(Query.class), eq(ProdutoDocument.class))).thenReturn(docs(2));

    ProdutoView.Pagina pagina = comoTenant(() -> service.listar(null, null, null, 2));

    assertThat(pagina.itens()).hasSize(2);
    assertThat(pagina.proximoCursor()).isNull();
    assertThat(pagina.plano()).as("sem cópia local, plano GRATUITO").isEqualTo(Plano.GRATUITO);
    assertThat(pagina.limitePlano()).isEqualTo(3);
  }

  @Test
  void filtrosDeSituacaoBuscaECursorEntramNaConsulta() {
    when(mongo.find(any(Query.class), eq(ProdutoDocument.class))).thenReturn(List.of());
    String cursor = ProdutoService.codificarCursor("SKU-5");

    comoTenant(() -> service.listar("  ca.fe ", true, cursor, 10));

    ArgumentCaptor<Query> contagens = ArgumentCaptor.forClass(Query.class);
    verify(mongo, times(2)).count(contagens.capture(), eq(ProdutoDocument.class));
    String total = json(contagens.getAllValues().get(0));
    assertThat(total)
        .contains("\"ativo\": true")
        .contains("\\\\Qca.fe\\\\E") // texto literal, sem espaços e sem virar regex
        .contains("\"nome\"")
        .contains("\"sku\"")
        .doesNotContain("$gt");
    assertThat(json(contagens.getAllValues().get(1)))
        .as("usados conta o tenant inteiro, sem filtro")
        .doesNotContain("ativo")
        .contains("\"tenantId\": \"loja-a\"");
    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(consulta.capture(), eq(ProdutoDocument.class));
    assertThat(json(consulta.getValue()))
        .contains("\"$gt\": \"SKU-5\"")
        .contains("\"ativo\": true")
        .contains("\\\\Qca.fe\\\\E");
  }

  @Test
  void buscaECursorEmBrancoSaoIgnorados() {
    when(mongo.find(any(Query.class), eq(ProdutoDocument.class))).thenReturn(List.of());

    comoTenant(() -> service.listar("   ", null, " ", 10));

    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(consulta.capture(), eq(ProdutoDocument.class));
    assertThat(json(consulta.getValue()))
        .doesNotContain("$regex")
        .doesNotContain("$gt")
        .doesNotContain("ativo");
  }

  @Test
  void cursorIdaEVoltaECursorInvalidoE400() {
    assertThat(ProdutoService.codificarCursor("SKU-ÁÉ")).doesNotContain("=");
    assertThat(ProdutoService.decodificarCursor(ProdutoService.codificarCursor("SKU-ÁÉ")))
        .isEqualTo("SKU-ÁÉ");
    assertThatThrownBy(() -> ProdutoService.decodificarCursor("não é base64!"))
        .isInstanceOf(CatalogoExceptions.RequisicaoInvalida.class)
        .hasMessage("cursor inválido.");
  }
}
