package br.dev.plataforma.contracttesting;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.events.EventSubscriber;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.specific.SpecificRecord;

/**
 * Um {@link EventSubscriber} dublê que guarda os efeitos que o serviço registra, para o teste de
 * contrato entregar a eles o evento do pact como o {@code EventSubscriber} entregaria: dentro do
 * tenant do evento. Deduplicação, transação e dead letter ficam com os *IT.
 */
public final class Assinaturas {

  private final Map<Class<?>, Consumer<Object>> efeitos = new HashMap<>();
  private final EventSubscriber subscriber = mock(EventSubscriber.class);

  @SuppressWarnings("unchecked")
  public Assinaturas() {
    doAnswer(
            i -> {
              efeitos.put(i.getArgument(0), (Consumer<Object>) i.getArgument(2));
              return subscriber;
            })
        .when(subscriber)
        .on(any(), anyString(), any());
    doAnswer(
            i -> {
              efeitos.put(i.getArgument(0), (Consumer<Object>) i.getArgument(2));
              return subscriber;
            })
        .when(subscriber)
        .onPlatform(any(), anyString(), any());
  }

  /** O dublê a passar para a configuração que registra os consumidores. */
  public EventSubscriber subscriber() {
    return subscriber;
  }

  /** Entrega o evento ao efeito registrado para o tipo dele, no tenant do evento. */
  public void entregar(SpecificRecord evento) {
    Consumer<Object> efeito = efeitos.get(evento.getClass());
    if (efeito == null) {
      throw new IllegalStateException(
          "Nenhum consumidor registrado para " + evento.getClass().getSimpleName());
    }
    TenantId tenant = TenantId.of(String.valueOf(((GenericRecord) evento).get("tenantId")));
    TenantContext.runAs(tenant, () -> efeito.accept(evento));
  }

  /** Monta o evento a partir do JSON do pact e o entrega. Devolve o evento montado. */
  public <T extends SpecificRecord> T entregar(String json, Class<T> tipo) {
    T evento = AvroJson.fromJson(json, tipo);
    entregar(evento);
    return evento;
  }
}
