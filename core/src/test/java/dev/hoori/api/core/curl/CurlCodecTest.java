package dev.hoori.api.core.curl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import java.util.List;
import org.junit.jupiter.api.Test;

class CurlCodecTest {

  @Test
  void detectsCurlCommands() {
    assertTrue(CurlCodec.looksLikeCurl("curl https://api.example.com"));
    assertTrue(CurlCodec.looksLikeCurl("  CURL -X POST https://api.example.com"));
    assertFalse(CurlCodec.looksLikeCurl("https://curl.se"));
    assertFalse(CurlCodec.looksLikeCurl("curl"));
  }

  @Test
  void parsesMultilinePostWithBearerAuthHeadersParamsAndJsonBody() {
    String cmd = """
        curl -X POST 'https://api.example.com/v1/users?active=true&role=admin' \\
          -H 'Authorization: Bearer tok_123' \\
          -H 'X-Trace: abc' \\
          -H 'Content-Type: application/json' \\
          --data-raw '{"name":"Ada"}'
        """;

    HttpRequestSpec spec = CurlCodec.parse(cmd);
    assertEquals(HttpMethod.POST, spec.method());
    assertEquals("https://api.example.com/v1/users", spec.url());
    assertEquals(
        List.of(KeyValue.of("active", "true"), KeyValue.of("role", "admin")), spec.queryParams());
    assertEquals(new RequestAuth.Bearer("tok_123"), spec.auth());
    assertEquals(2, spec.headers().size());
    assertEquals(new RequestBody.Json("{\"name\":\"Ada\"}"), spec.body());
  }

  @Test
  void parsesFormAndBasicAuthAndGetDataFlag() {
    HttpRequestSpec formSpec =
        CurlCodec.parse("curl -u \"ada:s3cr3t\" --data-urlencode \"grant_type=client_credentials\""
            + " https://auth.example.com/token");
    assertEquals(HttpMethod.POST, formSpec.method());
    assertEquals(new RequestAuth.Basic("ada", "s3cr3t"), formSpec.auth());
    var form = assertInstanceOf(RequestBody.FormUrlEncoded.class, formSpec.body());
    assertEquals(List.of(KeyValue.of("grant_type", "client_credentials")), form.fields());

    HttpRequestSpec getSpec =
        CurlCodec.parse("curl -G -d 'q=hello+world' https://api.example.com/search");
    assertEquals(HttpMethod.GET, getSpec.method());
    assertEquals(List.of(KeyValue.of("q", "hello world")), getSpec.queryParams());
    assertEquals(RequestBody.NONE, getSpec.body());
  }

  @Test
  void formatAndParseRoundTripRequestSpec() {
    var original = HttpRequestSpec.untitled()
        .withMethod(HttpMethod.PATCH)
        .withUrl("https://api.example.com/items/42")
        .withQueryParams(List.of(KeyValue.of("dryRun", "true")))
        .withHeaders(List.of(KeyValue.of("X-Env", "local")))
        .withAuth(new RequestAuth.Bearer("{{token}}"))
        .withBody(new RequestBody.Json("{\"title\":\"O'Brien\"}"));

    String exported = CurlCodec.format(original);
    HttpRequestSpec reparsed = CurlCodec.parse(exported);
    assertEquals(original.method(), reparsed.method());
    assertEquals(original.url(), reparsed.url());
    assertEquals(original.queryParams(), reparsed.queryParams());
    assertEquals(original.auth(), reparsed.auth());
    assertEquals(original.body(), reparsed.body());
  }

  @Test
  void rejectsMalformedCurlCommands() {
    assertThrows(IllegalArgumentException.class, () -> CurlCodec.parse("   "));
    assertThrows(IllegalArgumentException.class, () -> CurlCodec.parse("curl -X GET"));
    assertThrows(
        IllegalArgumentException.class, () -> CurlCodec.parse("curl 'https://unclosed.example"));
  }
}
