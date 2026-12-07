package br.dev.plataforma.contracttesting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.dev.plataforma.contracts.pedidos.PedidoCancelado;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class EventosTest {

  @Test
  void metadadosTrazemOTopicoDoCatalogo() {
    assertThat(Eventos.metadados(PedidoCriado.class, "pedidoId"))
        .containsEntry(Eventos.TOPICO, "persistent://plataforma/pedidos/pedido.criado.v1")
        .containsEntry(Eventos.CHAVE, "pedidoId")
        .containsEntry("contentType", "application/json");
  }

  @Test
  void mensagemLevaOEventoEmJsonEOTopico() {
    PedidoCriado evento = AvroJson.fromJson("{\"pedidoId\":\"ped-1\"}", PedidoCriado.class);

    var mensagem = Eventos.mensagem(evento, "ped-1");

    assertThat(new String(mensagem.getMessageData(), StandardCharsets.UTF_8))
        .contains("\"pedidoId\":\"ped-1\"");
    assertThat(mensagem.getMetadata())
        .containsEntry(Eventos.TOPICO, "persistent://plataforma/pedidos/pedido.criado.v1")
        .containsEntry(Eventos.CHAVE, "pedidoId");
  }

  @Test
  void chaveQueNaoEhCampoDoEventoViraInterrogacao() {
    PedidoCriado evento = AvroJson.fromJson("{\"pedidoId\":\"ped-1\"}", PedidoCriado.class);

    assertThat(Eventos.campoCom(evento, "outra")).isEqualTo("?");
    assertThat(Eventos.campoCom(evento, evento.getEventId().toString())).isEqualTo("?");
  }

  @Test
  void entregaOEventoAoEfeitoRegistradoNoTenantDoEvento() {
    Assinaturas assinaturas = new Assinaturas();
    List<String> vistos = new ArrayList<>();
    assinaturas
        .subscriber()
        .on(
            PedidoCriado.class,
            "pedido-criado",
            e -> vistos.add(e.getPedidoId() + "@" + TenantContext.require().value()))
        .onPlatform(PedidoCancelado.class, "pedido-cancelado", e -> vistos.add("cancelado"));

    PedidoCriado criado =
        assinaturas.entregar(
            "{\"tenantId\":\"loja-a\",\"pedidoId\":\"ped-1\"}", PedidoCriado.class);
    assinaturas.entregar("{\"tenantId\":\"loja-a\"}", PedidoCancelado.class);

    assertThat(criado.getPedidoId()).isEqualTo("ped-1");
    assertThat(vistos).containsExactly("ped-1@loja-a", "cancelado");
  }

  @Test
  void eventoSemConsumidorRegistradoFalha() {
    assertThatThrownBy(
            () -> new Assinaturas().entregar("{\"tenantId\":\"loja-a\"}", PedidoCriado.class))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("PedidoCriado");
  }
}
