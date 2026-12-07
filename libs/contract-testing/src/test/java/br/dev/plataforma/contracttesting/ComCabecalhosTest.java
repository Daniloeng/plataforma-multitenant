package br.dev.plataforma.contracttesting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ComCabecalhosTest {

  @Test
  void cabecalhosDoGatewaySubstituemOsDeFora() {
    MockHttpServletRequest original = new MockHttpServletRequest();
    original.addHeader("X-Usuario", "intruso");
    original.addHeader("X-Cliente-Id", "cli-forjado");
    original.addHeader("Accept", "application/json");

    var request =
        new GatewaySimulado.ComCabecalhos(original, Map.of("X-Usuario", "ana", "X-Papeis", "a,b"));

    assertThat(request.getHeader("x-usuario")).isEqualTo("ana");
    assertThat(request.getHeader("X-Cliente-Id")).isNull();
    assertThat(request.getHeader("Accept")).isEqualTo("application/json");
    assertThat(Collections.list(request.getHeaders("X-Papeis"))).containsExactly("a,b");
    assertThat(Collections.list(request.getHeaders("X-Cliente-Id"))).isEmpty();
    assertThat(Collections.list(request.getHeaders("Accept"))).containsExactly("application/json");
    assertThat(Collections.list(request.getHeaderNames()))
        .contains("Accept", "X-Usuario", "X-Papeis")
        .doesNotContain("X-Cliente-Id");
  }
}
