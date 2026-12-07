package br.dev.plataforma.contracttesting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.dev.plataforma.contracts.pedidos.ItemPedido;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.contracts.tenants.NivelIsolamento;
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracts.tenants.TenantAlterado;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.avro.Schema;
import org.junit.jupiter.api.Test;

class AvroJsonTest {

  private static final UUID ID = UUID.fromString("0b0e4a8e-7d3c-4b4b-9b6e-2f3c4d5e6f70");
  private static final Instant QUANDO = Instant.parse("2026-12-07T10:15:30.123Z");

  private static PedidoCriado pedido() {
    return PedidoCriado.newBuilder()
        .setEventId(ID)
        .setTenantId("distribuidora-aurora")
        .setOccurredAt(QUANDO)
        .setTraceparent(null)
        .setPedidoId("ped-1")
        .setClienteId("cli-1")
        .setItens(List.of(new ItemPedido("prd-1", "SKU-1", 2, 1500L)))
        .setTotalCentavos(3000L)
        .setMoeda("BRL")
        .setVersao(3L)
        .build();
  }

  @Test
  void eventoViraJsonSimples() throws Exception {
    var json = new ObjectMapper().readTree(AvroJson.toJson(pedido()));

    assertThat(json.get("eventId").asText()).isEqualTo(ID.toString());
    assertThat(json.get("occurredAt").asText()).isEqualTo("2026-12-07T10:15:30.123Z");
    assertThat(json.get("traceparent").isNull()).isTrue();
    assertThat(json.get("itens").get(0).get("quantidade").asInt()).isEqualTo(2);
    assertThat(json.get("itens").get(0).get("precoUnitarioCentavos").isIntegralNumber()).isTrue();
    assertThat(json.get("totalCentavos").asLong()).isEqualTo(3000L);
  }

  @Test
  void idaEVoltaDevolveOMesmoEvento() {
    PedidoCriado original = pedido();
    original.setTraceparent("00-abc-def-01");

    assertThat(AvroJson.fromJson(AvroJson.toJson(original), PedidoCriado.class))
        .isEqualTo(original);
  }

  @Test
  void enumsViramTextoEVoltam() {
    TenantAlterado evento =
        TenantAlterado.newBuilder()
            .setEventId(ID)
            .setTenantId("t-1")
            .setOccurredAt(QUANDO)
            .setNome("T")
            .setPlano(Plano.EMPRESARIAL)
            .setNivelIsolamento(NivelIsolamento.SILO)
            .setAtivo(true)
            .setVersao(1)
            .build();

    String json = AvroJson.toJson(evento);

    assertThat(json).contains("\"plano\":\"EMPRESARIAL\"", "\"ativo\":true");
    assertThat(AvroJson.fromJson(json, TenantAlterado.class)).isEqualTo(evento);
  }

  @Test
  void campoAusenteUsaODefaultOuUmValorNeutro() {
    PedidoCriado evento =
        AvroJson.fromJson(
            "{\"pedidoId\":\"ped-9\",\"itens\":[{\"sku\":\"S\"}]}", PedidoCriado.class);

    assertThat(evento.getPedidoId()).isEqualTo("ped-9");
    assertThat(evento.getMoeda()).isEqualTo("BRL");
    assertThat(evento.getVersao()).isZero();
    assertThat(evento.getTraceparent()).isNull();
    assertThat(evento.getEventId()).isEqualTo(new UUID(0, 0));
    assertThat(evento.getOccurredAt()).isEqualTo(Instant.EPOCH);
    assertThat(evento.getClienteId()).isEmpty();
    assertThat(evento.getItens().get(0).getSku()).isEqualTo("S");
    assertThat(evento.getItens().get(0).getQuantidade()).isZero();
  }

  @Test
  void enumAusenteFicaComOPrimeiroSimbolo() {
    TenantAlterado evento = AvroJson.fromJson("{\"nome\":\"X\"}", TenantAlterado.class);

    assertThat(evento.getPlano()).isEqualTo(Plano.values()[0]);
    assertThat(evento.getAtivo()).isFalse();
  }

  @Test
  void tiposNumericosENeutrosDeOutrosTipos() {
    Schema registro =
        new Schema.Parser()
            .parse(
                "{\"type\":\"record\",\"name\":\"R\",\"fields\":[{\"name\":\"d\",\"type\":\"double\"},"
                    + "{\"name\":\"f\",\"type\":\"float\"},{\"name\":\"l\",\"type\":{\"type\":\"array\",\"items\":\"int\"}}]}");

    assertThat(AvroJson.neutro(registro.getField("d").schema())).isEqualTo(0d);
    assertThat(AvroJson.neutro(registro.getField("f").schema())).isEqualTo(0f);
    assertThat(AvroJson.neutro(registro.getField("l").schema())).isEqualTo(List.of());
    assertThat(AvroJson.neutro(Schema.create(Schema.Type.BYTES))).isNull();
    var no = new ObjectMapper().getNodeFactory();
    assertThat(AvroJson.fromNode(no.numberNode(1.5), Schema.create(Schema.Type.DOUBLE)))
        .isEqualTo(1.5d);
    assertThat(AvroJson.fromNode(no.numberNode(1.5), Schema.create(Schema.Type.FLOAT)))
        .isEqualTo(1.5f);
    assertThat(AvroJson.toNode(2.5d, Schema.create(Schema.Type.DOUBLE)).asDouble()).isEqualTo(2.5d);
    assertThatThrownBy(() -> AvroJson.fromNode(no.textNode("x"), Schema.create(Schema.Type.BYTES)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void jsonInvalidoEhRecusado() {
    assertThatThrownBy(() -> AvroJson.fromJson("{", PedidoCriado.class))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("JSON inválido");
  }

  @Test
  void schemaSemClasseGeradaEhRecusado() {
    Schema semClasse =
        new Schema.Parser()
            .parse(
                "{\"type\":\"record\",\"name\":\"SemClasse\",\"namespace\":\"x.y\",\"fields\":[]}");
    Schema enumSemClasse =
        new Schema.Parser()
            .parse("{\"type\":\"enum\",\"name\":\"E\",\"namespace\":\"x.y\",\"symbols\":[\"A\"]}");

    assertThatThrownBy(() -> AvroJson.novoRegistro(semClasse))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("x.y.SemClasse");
    assertThatThrownBy(() -> AvroJson.simbolo(enumSemClasse, "A"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("x.y.E");
  }
}
