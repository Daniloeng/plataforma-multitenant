package br.dev.plataforma.catalogo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.dev.plataforma.contracts.tenants.NivelIsolamento;
import br.dev.plataforma.contracts.tenants.Plano;
import br.dev.plataforma.contracts.tenants.TenantAlterado;
import br.dev.plataforma.contracts.tenants.TenantCriado;
import br.dev.plataforma.core.TenantId;
import br.dev.plataforma.spring.events.EventSubscriber;
import br.dev.plataforma.spring.tenancy.TenantContext;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Cópia local do plano: grava se for nova ou mais recente; versão menor ou igual é ignorada
 * (eventos de tópicos diferentes chegam fora de ordem). A reentrega do mesmo eventId é barrada
 * antes, pelo IdempotentConsumer do EventSubscriber (coberto no CatalogoServiceIT).
 */
class TenantEventosTest {

  static final String TENANT = "loja-a";

  MongoOperations mongo;

  @BeforeEach
  void preparar() {
    mongo = mock(MongoOperations.class);
  }

  void guardado(long versao) {
    when(mongo.findOne(any(Query.class), eq(TenantPlano.class)))
        .thenReturn(new TenantPlano(TENANT, Plano.GRATUITO, true, versao));
  }

  void aplicar(TenantPlano novo) {
    TenantContext.runAs(new TenantId(TENANT), () -> TenantEventos.aplicar(mongo, novo));
  }

  @Test
  void tenantDesconhecidoEInserido() {
    TenantPlano novo = new TenantPlano(TENANT, Plano.PROFISSIONAL, true, 1);
    aplicar(novo);
    verify(mongo).insert(novo);
    verify(mongo, never()).findAndReplace(any(Query.class), any());
  }

  @Test
  void versaoMaiorSubstituiAGuardadaNoMesmoTenant() {
    guardado(3);
    TenantPlano novo = new TenantPlano(TENANT, Plano.EMPRESARIAL, false, 4);
    aplicar(novo);
    ArgumentCaptor<Query> consulta = ArgumentCaptor.forClass(Query.class);
    verify(mongo).findAndReplace(consulta.capture(), eq(novo));
    assertThat(consulta.getValue().getQueryObject().toJson())
        .contains("\"tenantId\": \"loja-a\"")
        .contains("\"_id\": \"loja-a\"");
    verify(mongo, never()).insert(any(TenantPlano.class));
  }

  @Test
  void versaoIgualEIgnorada() {
    guardado(3);
    aplicar(new TenantPlano(TENANT, Plano.EMPRESARIAL, true, 3));
    verify(mongo, never()).insert(any(TenantPlano.class));
    verify(mongo, never()).findAndReplace(any(Query.class), any());
  }

  @Test
  void versaoMenorChegandoAtrasadaEIgnorada() {
    guardado(5);
    aplicar(new TenantPlano(TENANT, Plano.EMPRESARIAL, true, 4));
    verify(mongo, never()).insert(any(TenantPlano.class));
    verify(mongo, never()).findAndReplace(any(Query.class), any());
  }

  @Test
  @SuppressWarnings("unchecked")
  void consumidoresTraduzemTenantCriadoComoAtivoETenantAlteradoComASituacaoDoEvento() {
    EventSubscriber subscriber = mock(EventSubscriber.class);
    doReturn(subscriber).when(subscriber).on(any(), anyString(), any());

    new TenantEventos().tenantEventHandlers(subscriber, mongo).afterSingletonsInstantiated();

    ArgumentCaptor<Consumer<TenantCriado>> criado = ArgumentCaptor.forClass(Consumer.class);
    verify(subscriber).on(eq(TenantCriado.class), eq(TenantEventos.CRIADO), criado.capture());
    ArgumentCaptor<Consumer<TenantAlterado>> alterado = ArgumentCaptor.forClass(Consumer.class);
    verify(subscriber).on(eq(TenantAlterado.class), eq(TenantEventos.ALTERADO), alterado.capture());

    TenantContext.runAs(
        new TenantId(TENANT),
        () ->
            criado
                .getValue()
                .accept(
                    TenantCriado.newBuilder()
                        .setEventId(UUID.randomUUID())
                        .setTenantId(TENANT)
                        .setOccurredAt(Instant.now())
                        .setNome("Loja A")
                        .setPlano(Plano.PROFISSIONAL)
                        .setNivelIsolamento(NivelIsolamento.values()[0])
                        .setVersao(1)
                        .build()));
    ArgumentCaptor<TenantPlano> inserido = ArgumentCaptor.forClass(TenantPlano.class);
    verify(mongo).insert(inserido.capture());
    assertThat(inserido.getValue().getPlano()).isEqualTo(Plano.PROFISSIONAL);
    assertThat(inserido.getValue().isAtivo()).isTrue();
    assertThat(inserido.getValue().getVersao()).isEqualTo(1);

    guardado(1);
    TenantContext.runAs(
        new TenantId(TENANT),
        () ->
            alterado
                .getValue()
                .accept(
                    TenantAlterado.newBuilder()
                        .setEventId(UUID.randomUUID())
                        .setTenantId(TENANT)
                        .setOccurredAt(Instant.now())
                        .setNome("Loja A")
                        .setPlano(Plano.EMPRESARIAL)
                        .setNivelIsolamento(NivelIsolamento.values()[0])
                        .setAtivo(false)
                        .setVersao(2)
                        .build()));
    ArgumentCaptor<TenantPlano> substituto = ArgumentCaptor.forClass(TenantPlano.class);
    verify(mongo).findAndReplace(any(Query.class), substituto.capture());
    assertThat(substituto.getValue().getTenantId()).isEqualTo(TENANT);
    assertThat(substituto.getValue().getPlano()).isEqualTo(Plano.EMPRESARIAL);
    assertThat(substituto.getValue().isAtivo()).isFalse();
    assertThat(substituto.getValue().getVersao()).isEqualTo(2);
  }
}
