package dev.hoori.api.services.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.EnvironmentVariable;
import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.HttpResponseData;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import dev.hoori.api.core.service.ServiceException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

class JdkRequestExecutionServiceTest {

  @Test
  void executesPostWithBearerAuthVariablesParamsJsonBodyAndParsesCookies() throws IOException {
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/echo", exchange -> {
      String query = exchange.getRequestURI().getRawQuery();
      String auth = exchange.getRequestHeaders().getFirst("Authorization");
      String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
      String requestBody =
          new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      String payload = "{\"method\":\""
          + exchange.getRequestMethod()
          + "\",\"query\":\""
          + query
          + "\",\"auth\":\""
          + auth
          + "\",\"contentType\":\""
          + contentType
          + "\",\"body\":"
          + requestBody
          + "}";
      byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.getResponseHeaders().add("Set-Cookie", "sid=abc; Path=/; HttpOnly; Secure");
      exchange.sendResponseHeaders(201, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    try (var service = new JdkRequestExecutionService()) {
      int port = server.getAddress().getPort();
      var env = new Environment(
          UUID.randomUUID(),
          "Test",
          List.of(
              EnvironmentVariable.plain("base", "http://127.0.0.1:" + port),
              EnvironmentVariable.secret("tok", "secret-jwt")));
      var spec = new HttpRequestSpec(
          UUID.randomUUID(),
          "Echo",
          HttpMethod.POST,
          "{{base}}/echo",
          List.of(KeyValue.of("q", "hello world"), new KeyValue("skip", "no", false)),
          List.of(),
          new RequestAuth.Bearer("{{tok}}"),
          new RequestBody.Json("{\"ping\":true}"),
          Duration.ofSeconds(5));

      HttpResponseData response = service.execute(spec, env).join();
      assertEquals(201, response.statusCode());
      assertTrue(response.isJson());
      assertTrue(response.bodyText().contains("\"method\":\"POST\""));
      assertTrue(response.bodyText().contains("\"query\":\"q=hello+world\""));
      assertTrue(response.bodyText().contains("\"auth\":\"Bearer secret-jwt\""));
      assertTrue(response.bodyText().contains("\"contentType\":\"application/json\""));
      assertTrue(response.bodyText().contains("\"ping\":true"));
      assertEquals(1, response.cookies().size());
      assertEquals("sid", response.cookies().getFirst().name());
      assertTrue(response.cookies().getFirst().httpOnly());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void executesFormUrlEncodedWithBasicAndApiKeyQueryAuth() throws IOException {
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/form", exchange -> {
      String auth = exchange.getRequestHeaders().getFirst("Authorization");
      String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
      String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      String out = auth + "|" + contentType + "|" + body;
      byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.createContext("/key", exchange -> {
      String query = exchange.getRequestURI().getRawQuery();
      byte[] bytes = query.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    try (var service = new JdkRequestExecutionService()) {
      int port = server.getAddress().getPort();
      var formSpec = HttpRequestSpec.untitled()
          .withMethod(HttpMethod.POST)
          .withUrl("http://127.0.0.1:" + port + "/form")
          .withAuth(new RequestAuth.Basic("ada", "secret"))
          .withBody(new RequestBody.FormUrlEncoded(
              List.of(KeyValue.of("a", "1 2"), KeyValue.of("b", "ok"))));
      HttpResponseData formResp = service.execute(formSpec, Environment.EMPTY).join();
      assertEquals(
          "Basic YWRhOnNlY3JldA==|application/x-www-form-urlencoded|a=1+2&b=ok",
          formResp.bodyText());

      var keySpec = HttpRequestSpec.untitled()
          .withUrl("http://127.0.0.1:" + port + "/key")
          .withAuth(new RequestAuth.ApiKey("api_key", "k123", RequestAuth.ApiKeyLocation.QUERY));
      HttpResponseData keyResp = service.execute(keySpec, Environment.EMPTY).join();
      assertEquals("api_key=k123", keyResp.bodyText());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void rejectsInvalidOrUnsupportedSchemeUrls() {
    try (var service = new JdkRequestExecutionService()) {
      var spec = HttpRequestSpec.untitled().withUrl("file:///etc/passwd");
      var failure = assertThrows(
          CompletionException.class,
          () -> service.execute(spec, Environment.EMPTY).join());
      assertInstanceOf(ServiceException.class, failure.getCause());
    }
  }

  @Test
  void enforcesMaximumResponseSize() throws IOException {
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/large", exchange -> {
      byte[] bytes = new byte[4096];
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    try (var service = new JdkRequestExecutionService(512)) {
      int port = server.getAddress().getPort();
      var spec = HttpRequestSpec.untitled().withUrl("http://127.0.0.1:" + port + "/large");
      var failure = assertThrows(
          CompletionException.class,
          () -> service.execute(spec, Environment.EMPTY).join());
      assertInstanceOf(ServiceException.class, failure.getCause());
    } finally {
      server.stop(0);
    }
  }
}
