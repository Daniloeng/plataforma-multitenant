package br.dev.plataforma.contracttesting;

import br.dev.plataforma.spring.tenancy.TenantContextFilter;
import br.dev.plataforma.spring.web.CallerArgumentResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.List;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * MockMvc de um serviço para verificar o pact do frontend (ADR-0019): os controllers de verdade,
 * com o tratamento de erros do serviço, o JSON configurado como no {@code application.yml} (datas
 * em ISO 8601), o {@link TenantContextFilter} e o {@link GatewaySimulado} na frente. Os serviços de
 * domínio ficam com dublês preparados em cada estado do provedor.
 */
public final class ProvedorHttp {

  private ProvedorHttp() {}

  /** O mesmo ObjectMapper do Spring Boot com {@code write-dates-as-timestamps: false}. */
  public static ObjectMapper json() {
    return Jackson2ObjectMapperBuilder.json()
        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .build();
  }

  /**
   * @param controllers controllers do serviço
   * @param advices tratamento de erros (o {@code ApiErrors} do serviço)
   * @param semTenant caminhos da API que não exigem {@code X-Tenant-Id} (como no {@code
   *     application.yml} do serviço)
   */
  public static MockMvc mockMvc(
      List<Object> controllers, List<Object> advices, List<String> semTenant) {
    ObjectMapper json = json();
    return MockMvcBuilders.standaloneSetup(controllers.toArray())
        .setControllerAdvice(advices.toArray())
        .setCustomArgumentResolvers(new CallerArgumentResolver())
        .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
        .addFilters(
            new GatewaySimulado(), new TenantContextFilter(List.of("/api/v1/**"), semTenant, json))
        .build();
  }
}
