package br.dev.plataforma.contracttesting;

import br.dev.plataforma.spring.web.Caller;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Faz, na verificação de um pact, o papel do gateway (ADR-0009): troca o token pelos cabeçalhos
 * {@code X-Usuario}, {@code X-Papeis} e {@code X-Cliente-Id}, e recusa com 403 o {@code
 * X-Tenant-Id} de um tenant que não é do usuário. O frontend grava nos pacts o token de
 * demonstração {@code demo-<usuario>}; os usuários, papéis e tenants são os do modo demo ({@code
 * frontend/src/auth/demoUsers.ts}), não os do realm do Keycloak. Cabeçalhos com esses nomes vindos
 * de fora são descartados, como no gateway real. Não simula o catálogo de tenants (suspenso,
 * inexistente) nem o rate limit: isso é provado nos testes do próprio gateway.
 */
public class GatewaySimulado extends OncePerRequestFilter {

  /**
   * Usuário de demonstração: papéis, cliente B2B (comprador) e tenants que pode usar ({@code null}:
   * todos, como o admin).
   */
  public record Usuario(String nome, Set<String> papeis, String clienteId, Set<String> tenants) {

    boolean podeUsar(String tenant) {
      return tenants == null || tenants.contains(tenant);
    }
  }

  public static final Map<String, Usuario> USUARIOS =
      Map.of(
          "demo-admin",
          new Usuario("admin", Set.of(Caller.ADMIN), null, null),
          "demo-ana",
          new Usuario(
              "ana",
              Set.of(Caller.GESTOR),
              null,
              Set.of("distribuidora-aurora", "atacado-vale-verde")),
          "demo-bruno",
          new Usuario(
              "bruno", Set.of(Caller.COMPRADOR), "cli-bruno", Set.of("farmaceutica-boa-saude")));

  private static final Set<String> ESCRITOS_PELO_GATEWAY =
      Set.of(
          Caller.USUARIO_HEADER.toLowerCase(),
          Caller.PAPEIS_HEADER.toLowerCase(),
          Caller.CLIENTE_HEADER.toLowerCase());

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String autorizacao = request.getHeader("Authorization");
    Usuario usuario =
        autorizacao != null && autorizacao.startsWith("Bearer ")
            ? USUARIOS.get(autorizacao.substring("Bearer ".length()).strip())
            : null;
    if (usuario == null) {
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
      return;
    }
    String tenant = request.getHeader("X-Tenant-Id");
    if (tenant != null && !usuario.podeUsar(tenant.strip())) {
      // Como o TenantAccessFilter do gateway: tenant fora da claim tenants do token.
      response.setStatus(HttpServletResponse.SC_FORBIDDEN);
      response.setContentType("application/problem+json");
      response
          .getWriter()
          .write(
              "{\"type\":\"https://plataforma.dev.br/problemas/acesso-negado\","
                  + "\"title\":\"Acesso negado\",\"status\":403}");
      return;
    }
    Map<String, String> extras = new LinkedHashMap<>();
    extras.put(Caller.USUARIO_HEADER, usuario.nome());
    extras.put(Caller.PAPEIS_HEADER, String.join(",", usuario.papeis()));
    if (usuario.clienteId() != null) {
      extras.put(Caller.CLIENTE_HEADER, usuario.clienteId());
    }
    chain.doFilter(new ComCabecalhos(request, extras), response);
  }

  /** A requisição com os cabeçalhos que o gateway escreve. */
  static final class ComCabecalhos extends HttpServletRequestWrapper {
    private final Map<String, String> extras;

    ComCabecalhos(HttpServletRequest request, Map<String, String> extras) {
      super(request);
      this.extras = extras;
    }

    private String doGateway(String nome) {
      return extras.entrySet().stream()
          .filter(e -> e.getKey().equalsIgnoreCase(nome))
          .map(Map.Entry::getValue)
          .findFirst()
          .orElse(null);
    }

    @Override
    public String getHeader(String nome) {
      if (ESCRITOS_PELO_GATEWAY.contains(nome.toLowerCase())) {
        return doGateway(nome);
      }
      return super.getHeader(nome);
    }

    @Override
    public Enumeration<String> getHeaders(String nome) {
      if (ESCRITOS_PELO_GATEWAY.contains(nome.toLowerCase())) {
        String valor = doGateway(nome);
        return Collections.enumeration(valor == null ? Set.of() : Set.of(valor));
      }
      return super.getHeaders(nome);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
      Set<String> nomes = new LinkedHashSet<>();
      for (String nome : Collections.list(super.getHeaderNames())) {
        if (!ESCRITOS_PELO_GATEWAY.contains(nome.toLowerCase())) {
          nomes.add(nome);
        }
      }
      nomes.addAll(extras.keySet());
      return Collections.enumeration(nomes);
    }
  }
}
