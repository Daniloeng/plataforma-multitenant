package org.springframework.web.servlet.mvc.method.annotation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;

/**
 * Faz o papel do servidor HTTP para um {@link SseEmitter} nos testes de componente: grava o que foi
 * enviado e guarda os callbacks de timeout, erro e conclusão para o teste disparar. Fica neste
 * pacote porque o {@code Handler} do Spring é interno.
 */
public final class GravadorSse implements ResponseBodyEmitter.Handler {

  /** Um evento SSE: o texto do cabeçalho (event, id, comentário) e os objetos de dados. */
  public record Evento(String texto, List<Object> dados) {}

  private static final Pattern ID = Pattern.compile("id:(\\d+)");

  private final List<Evento> eventos = new CopyOnWriteArrayList<>();
  private volatile IOException falhaNoEnvio;
  private volatile boolean concluido;
  private volatile Throwable erro;
  private volatile Runnable timeout;
  private volatile Runnable conclusao;
  private volatile Consumer<Throwable> aoFalhar;

  private GravadorSse() {}

  /** Liga o emissor ao gravador, como o Spring MVC faz ao devolver a resposta. */
  public static GravadorSse conectar(ResponseBodyEmitter emitter) throws IOException {
    GravadorSse gravador = new GravadorSse();
    emitter.initialize(gravador);
    return gravador;
  }

  /** Daqui em diante, todo envio falha como se o cliente tivesse ido embora. */
  public void clienteFoiEmbora() {
    falhaNoEnvio = new IOException("Broken pipe");
  }

  public List<Evento> eventos() {
    return List.copyOf(eventos);
  }

  /** Versões (campo id) dos eventos de dados, na ordem de envio. */
  public List<Long> versoes() {
    List<Long> ids = new ArrayList<>();
    for (Evento e : eventos) {
      Matcher m = ID.matcher(e.texto());
      if (m.find()) {
        ids.add(Long.parseLong(m.group(1)));
      }
    }
    return ids;
  }

  public long pings() {
    return eventos.stream().filter(e -> e.texto().contains(":ping")).count();
  }

  public boolean concluido() {
    return concluido;
  }

  public Throwable erro() {
    return erro;
  }

  public void dispararTimeout() {
    timeout.run();
  }

  public void dispararConclusao() {
    conclusao.run();
  }

  public void dispararErro(Throwable t) {
    aoFalhar.accept(t);
  }

  @Override
  public void send(Object data, MediaType mediaType) throws IOException {
    send(Set.of(new ResponseBodyEmitter.DataWithMediaType(data, mediaType)));
  }

  @Override
  public void send(Set<ResponseBodyEmitter.DataWithMediaType> items) throws IOException {
    if (falhaNoEnvio != null) {
      throw falhaNoEnvio;
    }
    StringBuilder texto = new StringBuilder();
    List<Object> dados = new ArrayList<>();
    for (ResponseBodyEmitter.DataWithMediaType item : items) {
      if (item.getData() instanceof String s) {
        texto.append(s);
      } else {
        dados.add(item.getData());
      }
    }
    eventos.add(new Evento(texto.toString(), dados));
  }

  @Override
  public void complete() {
    concluido = true;
  }

  @Override
  public void completeWithError(Throwable failure) {
    erro = failure;
  }

  @Override
  public void onTimeout(Runnable callback) {
    timeout = callback;
  }

  @Override
  public void onError(Consumer<Throwable> callback) {
    aoFalhar = callback;
  }

  @Override
  public void onCompletion(Runnable callback) {
    conclusao = callback;
  }
}
