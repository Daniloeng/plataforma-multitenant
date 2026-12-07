package br.dev.plataforma.contracttesting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.avro.LogicalType;
import org.apache.avro.LogicalTypes;
import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificData;
import org.apache.avro.specific.SpecificRecord;

/**
 * Eventos Avro como JSON simples, para os pacts de mensagem (ADR-0019). O Pulsar transporta Avro
 * binário; o pact descreve o mesmo evento em JSON: {@code uuid} e enums viram texto, {@code
 * timestamp-millis} vira data-hora ISO 8601 e uma união {@code ["null", T]} vira o valor ou {@code
 * null}.
 *
 * <p>O consumidor declara só os campos que usa. Ao montar o evento a partir do pact, campo ausente
 * recebe o default do schema ou, sem default, um valor neutro do tipo: o teste do consumidor prova
 * que ele funciona sem depender dos demais campos.
 */
public final class AvroJson {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  private AvroJson() {}

  /** O evento em JSON, campo a campo do schema. */
  public static String toJson(SpecificRecord evento) {
    try {
      return JSON.writeValueAsString(toNode(evento, evento.getSchema()));
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Monta o evento a partir do JSON de um pact. */
  public static <T extends SpecificRecord> T fromJson(String json, Class<T> tipo) {
    try {
      Schema schema = instancia(tipo).getSchema();
      return tipo.cast(fromNode(JSON.readTree(json), schema));
    } catch (java.io.IOException e) {
      throw new IllegalArgumentException("JSON inválido: " + e.getMessage(), e);
    }
  }

  static JsonNode toNode(Object valor, Schema schema) {
    if (valor == null) {
      return NODES.nullNode();
    }
    return switch (schema.getType()) {
      case RECORD -> {
        SpecificRecord registro = (SpecificRecord) valor;
        ObjectNode objeto = NODES.objectNode();
        for (Schema.Field campo : schema.getFields()) {
          objeto.set(campo.name(), toNode(registro.get(campo.pos()), campo.schema()));
        }
        yield objeto;
      }
      case UNION -> toNode(valor, semNull(schema));
      case ARRAY -> {
        ArrayNode lista = NODES.arrayNode();
        for (Object item : (List<?>) valor) {
          lista.add(toNode(item, schema.getElementType()));
        }
        yield lista;
      }
      case LONG ->
          valor instanceof Instant instante
              ? NODES.textNode(instante.toString())
              : NODES.numberNode(((Number) valor).longValue());
      case INT -> NODES.numberNode(((Number) valor).intValue());
      case BOOLEAN -> NODES.booleanNode((Boolean) valor);
      case DOUBLE, FLOAT -> NODES.numberNode(((Number) valor).doubleValue());
      default -> NODES.textNode(valor.toString());
    };
  }

  static Object fromNode(JsonNode no, Schema schema) {
    if (schema.getType() == Schema.Type.UNION) {
      return no == null || no.isNull() ? null : fromNode(no, semNull(schema));
    }
    if (no == null || no.isNull()) {
      return neutro(schema);
    }
    LogicalType logico = schema.getLogicalType();
    return switch (schema.getType()) {
      case RECORD -> {
        SpecificRecord registro = novoRegistro(schema);
        for (Schema.Field campo : schema.getFields()) {
          JsonNode valor = no.get(campo.name());
          registro.put(
              campo.pos(),
              valor == null && campo.hasDefaultValue()
                  ? SpecificData.get().getDefaultValue(campo)
                  : fromNode(valor, campo.schema()));
        }
        yield registro;
      }
      case ARRAY -> {
        List<Object> lista = new ArrayList<>();
        no.forEach(item -> lista.add(fromNode(item, schema.getElementType())));
        yield lista;
      }
      case ENUM -> simbolo(schema, no.asText());
      case STRING ->
          logico instanceof LogicalTypes.Uuid ? UUID.fromString(no.asText()) : no.asText();
      case LONG ->
          logico instanceof LogicalTypes.TimestampMillis ? Instant.parse(no.asText()) : no.asLong();
      case INT -> no.asInt();
      case BOOLEAN -> no.asBoolean();
      case DOUBLE -> no.asDouble();
      case FLOAT -> (float) no.asDouble();
      default -> throw new IllegalArgumentException("Tipo Avro sem suporte: " + schema.getType());
    };
  }

  /** Valor neutro de um campo sem default que o pact não trouxe. */
  static Object neutro(Schema schema) {
    LogicalType logico = schema.getLogicalType();
    return switch (schema.getType()) {
      case RECORD -> fromNode(NODES.objectNode(), schema);
      case ARRAY -> new ArrayList<>();
      case ENUM -> simbolo(schema, schema.getEnumSymbols().get(0));
      case STRING -> logico instanceof LogicalTypes.Uuid ? new UUID(0, 0) : "";
      case LONG -> logico instanceof LogicalTypes.TimestampMillis ? Instant.EPOCH : 0L;
      case INT -> 0;
      case BOOLEAN -> false;
      case DOUBLE -> 0d;
      case FLOAT -> 0f;
      default -> null;
    };
  }

  /**
   * Instância vazia da classe gerada do registro. Pelo nome do schema, sem o {@code SpecificData}:
   * o Avro só instancia por reflexão classes de pacotes liberados por propriedade de sistema.
   */
  static SpecificRecord novoRegistro(Schema schema) {
    try {
      return instancia(Class.forName(schema.getFullName()));
    } catch (ClassNotFoundException e) {
      throw new IllegalArgumentException("Sem classe gerada para " + schema.getFullName(), e);
    }
  }

  private static SpecificRecord instancia(Class<?> tipo) {
    try {
      return (SpecificRecord) tipo.getDeclaredConstructor().newInstance();
    } catch (ReflectiveOperationException e) {
      throw new IllegalArgumentException("Sem construtor vazio em " + tipo.getName(), e);
    }
  }

  /** Símbolo do enum gerado, pelo nome do schema (mesmo motivo de {@link #novoRegistro}). */
  @SuppressWarnings({"unchecked", "rawtypes"})
  static Object simbolo(Schema schema, String nome) {
    try {
      return Enum.valueOf((Class) Class.forName(schema.getFullName()), nome);
    } catch (ClassNotFoundException e) {
      throw new IllegalArgumentException("Sem enum gerado para " + schema.getFullName(), e);
    }
  }

  private static Schema semNull(Schema uniao) {
    return uniao.getTypes().stream()
        .filter(t -> t.getType() != Schema.Type.NULL)
        .findFirst()
        .orElseThrow();
  }
}
