package br.dev.plataforma.pagamentos;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.dev.plataforma.contracts.pedidos.PedidoCancelado;
import br.dev.plataforma.contracts.pedidos.PedidoCriado;
import br.dev.plataforma.spring.events.EventSubscriber;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Os nomes das assinaturas fazem parte da deduplicação: mudá-los reprocessa o tópico inteiro
 * (cobrança em dobro só não acontece por causa da consulta antes de cobrar).
 */
class PedidoEventosTest {

  @Test
  void assinaPedidoCriadoEPedidoCanceladoComNomesEstaveis() {
    EventSubscriber subscriber = mock(EventSubscriber.class);
    when(subscriber.on(any(), any(), any())).thenReturn(subscriber);
    CobrancaService cobranca = mock(CobrancaService.class);

    new PedidoEventos().pedidoEventHandlers(subscriber, cobranca).afterSingletonsInstantiated();

    ArgumentCaptor<Consumer<PedidoCriado>> criado = ArgumentCaptor.captor();
    ArgumentCaptor<Consumer<PedidoCancelado>> cancelado = ArgumentCaptor.captor();
    verify(subscriber).on(eq(PedidoCriado.class), eq("pedido-criado"), criado.capture());
    verify(subscriber).on(eq(PedidoCancelado.class), eq("pedido-cancelado"), cancelado.capture());

    PedidoCriado eventoCriado = new PedidoCriado();
    PedidoCancelado eventoCancelado = new PedidoCancelado();
    criado.getValue().accept(eventoCriado);
    cancelado.getValue().accept(eventoCancelado);
    verify(cobranca).cobrar(eventoCriado);
    verify(cobranca).cancelar(eventoCancelado);
  }
}
