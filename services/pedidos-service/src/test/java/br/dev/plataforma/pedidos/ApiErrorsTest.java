package br.dev.plataforma.pedidos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.isolation.TenantMigratingException;
import br.dev.plataforma.spring.web.Caller;
import br.dev.plataforma.spring.web.ForbiddenException;
import com.mongodb.MongoCommandException;
import com.mongodb.ServerAddress;
import java.net.URI;
import java.util.List;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

/** Tradução de cada erro em Problem Details (RFC 9457): status, type, title e detail. */
class ApiErrorsTest {

  private final ApiErrors erros = new ApiErrors();

  private static void confere(
      ProblemDetail p, HttpStatus status, String tipo, String titulo, String detalhe) {
    assertThat(p.getStatus()).isEqualTo(status.value());
    assertThat(p.getType()).isEqualTo(URI.create("https://plataforma.dev.br/problemas/" + tipo));
    assertThat(p.getTitle()).isEqualTo(titulo);
    if (detalhe != null) {
      assertThat(p.getDetail()).isEqualTo(detalhe);
    }
  }

  private static MongoCommandException writeConflict() {
    return new MongoCommandException(
        new BsonDocument("code", new BsonInt32(ApiErrors.WRITE_CONFLICT)), new ServerAddress());
  }

  @Test
  void pedidoNaoEncontradoDa404() {
    confere(
        erros.naoEncontrado(new PedidosExceptions.NaoEncontrado("ped-1")),
        HttpStatus.NOT_FOUND,
        "nao-encontrado",
        "Pedido não encontrado",
        "Pedido 'ped-1' não encontrado.");
  }

  @Test
  void muitasConexoesDa429() {
    confere(
        erros.muitasConexoes(new LinhaDoTempo.MuitasConexoes("cheio")),
        HttpStatus.TOO_MANY_REQUESTS,
        "muitas-conexoes",
        "Muitas conexões abertas",
        "cheio");
  }

  @Test
  void tenantEmMigracaoDa503ComRetryAfter() {
    ResponseEntity<ProblemDetail> resposta =
        erros.tenantEmMigracao(new TenantMigratingException(TenantId.of("acme")));
    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(resposta.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
    confere(
        resposta.getBody(),
        HttpStatus.SERVICE_UNAVAILABLE,
        "tenant-em-migracao",
        "Tenant em migração",
        null);
  }

  @Test
  void linhaDoTempoIndisponivelDa503() {
    confere(
        erros.linhaIndisponivel(new LinhaDoTempo.Indisponivel()),
        HttpStatus.SERVICE_UNAVAILABLE,
        "indisponivel",
        "Serviço indisponível",
        "A linha do tempo está indisponível nesta instância. Tente de novo em instantes.");
  }

  @Test
  void chaveReutilizadaDa409() {
    confere(
        erros.chaveReutilizada(new PedidosExceptions.ChaveReutilizada()),
        HttpStatus.CONFLICT,
        "chave-reutilizada",
        "Idempotency-Key reutilizada",
        null);
  }

  @Test
  void produtoIndisponivelDa409ListandoOsProdutos() {
    ProblemDetail p =
        erros.produtoIndisponivel(new PedidosExceptions.ProdutoIndisponivel(List.of("p1", "p2")));
    confere(
        p,
        HttpStatus.CONFLICT,
        "produto-indisponivel",
        "Produto indisponível",
        "Produto indisponível (inexistente, inativo ou sem preço no catálogo): p1, p2.");
    assertThat(p.getProperties()).containsEntry("produtos", List.of("p1", "p2"));
  }

  @Test
  void pedidoJaCanceladoDa409() {
    confere(
        erros.jaCancelado(new PedidosExceptions.JaCancelado("ped-1")),
        HttpStatus.CONFLICT,
        "pedido-ja-cancelado",
        "Pedido já cancelado",
        "O pedido 'ped-1' já está cancelado.");
  }

  @Test
  void chaveDuplicadaNoIndiceDa409PedidoEmCriacao() {
    confere(
        erros.chaveDuplicada(new DuplicateKeyException("E11000")),
        HttpStatus.CONFLICT,
        "conflito",
        "Pedido em criação",
        "Outra requisição com a mesma Idempotency-Key está criando este pedido; repita em"
            + " instantes.");
  }

  @Test
  void tenantSuspensoDa403() {
    confere(
        erros.tenantSuspenso(new PedidosExceptions.TenantSuspenso()),
        HttpStatus.FORBIDDEN,
        "tenant-suspenso",
        "Tenant suspenso",
        null);
  }

  @Test
  void semPapelDa403AcessoNegado() {
    ForbiddenException e =
        org.junit.jupiter.api.Assertions.assertThrows(
            ForbiddenException.class,
            () -> new Caller("x", java.util.Set.of(), null).requireAnyRole(Caller.GESTOR));
    confere(erros.semPermissao(e), HttpStatus.FORBIDDEN, "acesso-negado", "Acesso negado", null);
  }

  @Test
  void versaoDesatualizadaDa409AlteracaoConcorrente() {
    confere(
        erros.alteracaoConcorrente(new OptimisticLockingFailureException("versão")),
        HttpStatus.CONFLICT,
        "conflito",
        "Alteração concorrente",
        "O pedido mudou durante a operação; leia de novo e repita.");
  }

  @Test
  void writeConflictDoMongoDa409() {
    confere(
        erros.transientConflict(new DataIntegrityViolationException("x", writeConflict())),
        HttpStatus.CONFLICT,
        "conflito",
        "Alteração concorrente",
        null);
    confere(
        erros.transientConflict(new UncategorizedMongoDbException("x", writeConflict())),
        HttpStatus.CONFLICT,
        "conflito",
        "Alteração concorrente",
        null);
  }

  @Test
  void bancoForaDoArOuTimeoutDa503() {
    confere(
        erros.transientConflict(new QueryTimeoutException("timeout")),
        HttpStatus.SERVICE_UNAVAILABLE,
        "indisponivel",
        "Serviço indisponível",
        "O banco de dados não respondeu; tente de novo em instantes.");
  }

  @Test
  void violacaoDeDadoQueNaoEWriteConflictSegueComo500() {
    DataIntegrityViolationException e = new DataIntegrityViolationException("validação");
    assertThatThrownBy(() -> erros.transientConflict(e)).isSameAs(e);
  }

  @Test
  void writeConflictEProcuradoEmTodaACadeiaDeCausas() {
    assertThat(ApiErrors.isWriteConflict(writeConflict())).isTrue();
    assertThat(
            ApiErrors.isWriteConflict(
                new RuntimeException(new IllegalStateException(writeConflict()))))
        .isTrue();
    assertThat(ApiErrors.isWriteConflict(new RuntimeException("outro"))).isFalse();
    MongoCommandException outroCodigo =
        new MongoCommandException(
            new BsonDocument("code", new BsonInt32(11000)), new ServerAddress());
    assertThat(ApiErrors.isWriteConflict(outroCodigo)).isFalse();
  }

  @Test
  void requisicaoInvalidaDa400ComAMensagem() {
    confere(
        erros.invalid(new PedidosExceptions.RequisicaoInvalida("limite errado")),
        HttpStatus.BAD_REQUEST,
        "requisicao-invalida",
        "Requisição inválida",
        "limite errado");
  }

  @Test
  void campoInvalidoDa400ListandoCampoEMotivoEmOrdem() throws Exception {
    BeanPropertyBindingResult resultado =
        new BeanPropertyBindingResult(new NovoPedido(List.of()), "novoPedido");
    resultado.addError(new FieldError("novoPedido", "itens", "tamanho deve ser entre 1 e 200"));
    resultado.addError(new FieldError("novoPedido", "itens[0].quantidade", "deve ser maior"));
    MethodParameter parametro =
        new MethodParameter(
            PedidoController.class.getMethod("criar", Caller.class, String.class, NovoPedido.class),
            2);

    ResponseEntity<Object> resposta =
        erros.handleMethodArgumentNotValid(
            new MethodArgumentNotValidException(parametro, resultado),
            new HttpHeaders(),
            HttpStatus.BAD_REQUEST,
            null);

    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    confere(
        (ProblemDetail) resposta.getBody(),
        HttpStatus.BAD_REQUEST,
        "requisicao-invalida",
        "Requisição inválida",
        "itens: tamanho deve ser entre 1 e 200; itens[0].quantidade: deve ser maior");
  }

  @Test
  void corpoIlegivelDa400ExplicandoOFormato() {
    ResponseEntity<Object> resposta =
        erros.handleHttpMessageNotReadable(
            new HttpMessageNotReadableException("json", new MockHttpInputMessage(new byte[0])),
            new HttpHeaders(),
            HttpStatus.BAD_REQUEST,
            null);
    assertThat(resposta.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    confere(
        (ProblemDetail) resposta.getBody(),
        HttpStatus.BAD_REQUEST,
        "requisicao-invalida",
        "Requisição inválida",
        "Corpo ilegível: confira o JSON (itens com produtoId e quantidade inteira).");
  }
}
