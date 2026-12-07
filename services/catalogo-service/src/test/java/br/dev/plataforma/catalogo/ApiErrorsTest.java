package br.dev.plataforma.catalogo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.dev.plataforma.spring.web.ForbiddenException;
import com.mongodb.MongoException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.http.ProblemDetail;

/** Cada erro de negócio vira um Problem Details (RFC 9457) com status, tipo e título próprios. */
class ApiErrorsTest {

  final ApiErrors errors = new ApiErrors();

  static void confere(ProblemDetail p, int status, String tipo, String titulo) {
    assertThat(p.getStatus()).isEqualTo(status);
    assertThat(p.getType()).hasToString("https://plataforma.dev.br/problemas/" + tipo);
    assertThat(p.getTitle()).isEqualTo(titulo);
    assertThat(p.getDetail()).isNotBlank();
  }

  @Test
  void errosDeNegocioViramProblemDetails() {
    ProblemDetail p = errors.naoEncontrado(new CatalogoExceptions.NaoEncontrado("p9"));
    confere(p, 404, "nao-encontrado", "Produto não encontrado");
    assertThat(p.getDetail()).contains("p9");

    p = errors.skuDuplicado(new CatalogoExceptions.SkuDuplicado("SKU-1"));
    confere(p, 409, "sku-duplicado", "SKU já cadastrado");
    assertThat(p.getDetail()).contains("SKU-1");

    p = errors.limiteDoPlano(new CatalogoExceptions.LimiteDoPlano("GRATUITO", 20));
    confere(p, 409, "limite-do-plano", "Limite do plano atingido");
    assertThat(p.getDetail()).contains("GRATUITO").contains("20");

    confere(
        errors.tenantSuspenso(new CatalogoExceptions.TenantSuspenso()),
        403,
        "tenant-suspenso",
        "Tenant suspenso");
    confere(
        errors.semPermissao(new ForbiddenException("Exige gestor")),
        403,
        "acesso-negado",
        "Acesso negado");
    p = errors.invalid(new CatalogoExceptions.RequisicaoInvalida("cursor inválido."));
    confere(p, 400, "requisicao-invalida", "Requisição inválida");
    assertThat(p.getDetail()).isEqualTo("cursor inválido.");
  }

  @Test
  void corridaNoIndiceUnicoDoSkuE409SkuDuplicado() {
    confere(
        errors.chaveDuplicada(new DuplicateKeyException("E11000")),
        409,
        "sku-duplicado",
        "SKU já cadastrado");
  }

  @Test
  void versaoDesatualizadaE409Conflito() {
    confere(
        errors.alteracaoConcorrente(new OptimisticLockingFailureException("v")),
        409,
        "conflito",
        "Alteração concorrente");
  }

  @Test
  void writeConflictE409MesmoAninhadoNaCausa() {
    var conflito =
        new UncategorizedMongoDbException(
            "x", new RuntimeException("embrulho", new MongoException(112, "WriteConflict")));
    assertThat(ApiErrors.isWriteConflict(conflito)).isTrue();
    confere(errors.transientConflict(conflito), 409, "conflito", "Alteração concorrente");

    var emGravacao =
        new DataIntegrityViolationException("x", new MongoException(112, "WriteConflict"));
    confere(errors.transientConflict(emGravacao), 409, "conflito", "Alteração concorrente");
  }

  @Test
  void timeoutOuOutroErroDoBancoE503() {
    confere(
        errors.transientConflict(new QueryTimeoutException("x")),
        503,
        "indisponivel",
        "Serviço indisponível");
    var outroCodigo =
        new UncategorizedMongoDbException("x", new MongoException(13, "Unauthorized"));
    assertThat(ApiErrors.isWriteConflict(outroCodigo)).isFalse();
    confere(errors.transientConflict(outroCodigo), 503, "indisponivel", "Serviço indisponível");
  }

  @Test
  void violacaoDeDadoQueNaoEWriteConflictSegueComo500() {
    var violacao = new DataIntegrityViolationException("documento inválido");
    assertThatThrownBy(() -> errors.transientConflict(violacao)).isSameAs(violacao);
  }
}
