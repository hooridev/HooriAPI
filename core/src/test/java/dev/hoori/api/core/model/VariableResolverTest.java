package dev.hoori.api.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VariableResolverTest {

  @Test
  void substitutesKnownVariablesAndPreservesUnknownOnes() {
    var vars = Map.of("baseUrl", "https://api.example.com", "version", "v2");
    assertEquals(
        "https://api.example.com/v2/{{missing}}",
        VariableResolver.resolve("{{ baseUrl }}/{{version}}/{{missing}}", vars));
  }

  @Test
  void substitutionIsSinglePassAndDoesNotReExpandValues() {
    var vars = Map.of("a", "{{b}}", "b", "secret");
    assertEquals("{{b}}", VariableResolver.resolve("{{a}}", vars));
  }

  @Test
  void resolvesRequestUrlHeadersParamsAuthAndBody() {
    var env = new Environment(
        UUID.randomUUID(),
        "Local",
        List.of(
            EnvironmentVariable.plain("host", "http://127.0.0.1:8080"),
            EnvironmentVariable.secret("token", "abc123"),
            new EnvironmentVariable(UUID.randomUUID(), "disabled", "ignored", false, false)));
    var spec = new HttpRequestSpec(
        UUID.randomUUID(),
        "Create Item",
        HttpMethod.POST,
        "{{host}}/items",
        List.of(KeyValue.of("ref", "{{disabled}}")),
        List.of(KeyValue.of("X-Host", "{{host}}")),
        new RequestAuth.Bearer("{{token}}"),
        new RequestBody.FormUrlEncoded(List.of(KeyValue.of("origin", "{{host}}"))),
        Duration.ofSeconds(10));

    var resolved = VariableResolver.resolve(spec, env);
    assertEquals("http://127.0.0.1:8080/items", resolved.url());
    assertEquals("{{disabled}}", resolved.queryParams().getFirst().value());
    assertEquals("http://127.0.0.1:8080", resolved.headers().getFirst().value());
    assertEquals(new RequestAuth.Bearer("abc123"), resolved.auth());
    assertEquals(
        new RequestBody.FormUrlEncoded(List.of(KeyValue.of("origin", "http://127.0.0.1:8080"))),
        resolved.body());
  }
}
