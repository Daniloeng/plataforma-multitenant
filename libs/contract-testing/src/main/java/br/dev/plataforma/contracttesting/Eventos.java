package br.dev.plataforma.contracttesting;

import au.com.dius.pact.provider.MessageAndMetadata;
import br.dev.plataforma.contracts.EventCatalog;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificRecord;

/**
 * Pacts de mensagem dos eventos Pulsar (ADR-0019). O consumidor declara o evento em JSON e, nos
 * metadados, o tópico e o campo que é a chave do agregado (a ordem por chave do Key_Shared depende
 * dela). O produtor devolve o evento que o código de produção montou e o campo cujo valor foi a
 * chave passada ao outbox. Um campo que sumiu ou uma chave trocada quebra a verificação; o tópico
 * vem do {@link EventCatalog} dos dois lados e só documenta o par.
 */
public final class Eventos {

  /** Metadado com o tópico Pulsar do evento. */
  public static final String TOPICO = "topico";

  /** Metadado com o nome do campo do evento que é a chave do agregado. */
  public static final String CHAVE = "chave";

  private Eventos() {}

  /**
   * Metadados que o consumidor espera: o tópico do catálogo de eventos e o campo que é a chave do
   * agregado (ex.: {@code pedidoId}).
   */
  public static Map<String, Object> metadados(
      Class<? extends SpecificRecord> tipo, String campoDaChave) {
    return Map.of(
        "contentType",
        "application/json",
        TOPICO,
        EventCatalog.defaultCatalog().of(tipo).topic(),
        CHAVE,
        campoDaChave);
  }

  /**
   * O evento produzido, como o verificador do provedor espera receber. {@code chave} é o agregado
   * que o código passou ao {@code Outbox.append}; o metadado leva o nome do campo com esse valor.
   */
  public static MessageAndMetadata mensagem(SpecificRecord evento, String chave) {
    return new MessageAndMetadata(
        AvroJson.toJson(evento).getBytes(StandardCharsets.UTF_8),
        metadados(evento.getClass(), campoCom(evento, chave)));
  }

  /** O primeiro campo do evento (fora o eventId) cujo valor é {@code chave}, ou "?" se nenhum. */
  static String campoCom(SpecificRecord evento, String chave) {
    return evento.getSchema().getFields().stream()
        .filter(c -> !c.name().equals("eventId"))
        .filter(c -> String.valueOf(evento.get(c.pos())).equals(chave))
        .map(Schema.Field::name)
        .findFirst()
        .orElse("?");
  }
}
