package br.dev.plataforma.pagamentos;

import static org.assertj.core.api.Assertions.assertThat;

import br.dev.plataforma.spring.web.ForbiddenException;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.http.ProblemDetail;

/** Cada erro vira o Problem Details (RFC 9457) com status, tipo, título e detalhe certos. */
class ApiErrorsTest {

  private final ApiErrors erros = new ApiErrors();

  @Test
  void pagamentoInexistenteVira404NaoEncontrado() {
    ProblemDetail p = erros.naoEncontrado(new NaoEncontrado("pag-9"));
    assertProblema(p, 404, "nao-encontrado", "Pagamento não encontrado");
    assertThat(p.getDetail()).isEqualTo("Pagamento 'pag-9' não encontrado.");
  }

  @Test
  void papelSemPermissaoVira403AcessoNegado() {
    ProblemDetail p = erros.semPermissao(new ForbiddenException("precisa ser gestor"));
    assertProblema(p, 403, "acesso-negado", "Acesso negado");
    assertThat(p.getDetail()).isEqualTo("precisa ser gestor");
  }

  @Test
  void parametroInvalidoVira400RequisicaoInvalida() {
    ProblemDetail p = erros.invalid(new RequisicaoInvalida("limite fora da faixa"));
    assertProblema(p, 400, "requisicao-invalida", "Requisição inválida");
    assertThat(p.getDetail()).isEqualTo("limite fora da faixa");
  }

  @Test
  void mongoForaDoArVira503SemVazarAMensagemInterna() {
    ProblemDetail p = erros.indisponivel(new UncategorizedMongoDbException("senha=segredo", null));
    assertProblema(p, 503, "indisponivel", "Serviço indisponível");
    assertThat(p.getDetail()).doesNotContain("segredo").contains("Tente de novo");
  }

  private static void assertProblema(ProblemDetail p, int status, String tipo, String titulo) {
    assertThat(p.getStatus()).isEqualTo(status);
    assertThat(p.getType()).hasToString("https://plataforma.dev.br/problemas/" + tipo);
    assertThat(p.getTitle()).isEqualTo(titulo);
  }
}
