package dev.hoori.api.core.model;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable specification of an HTTP request that can be stored in a workspace or executed by a
 * {@link dev.hoori.api.core.service.RequestExecutionService}.
 */
public record HttpRequestSpec(
    UUID id,
    String name,
    HttpMethod method,
    String url,
    List<KeyValue> queryParams,
    List<KeyValue> headers,
    RequestAuth auth,
    RequestBody body,
    Duration timeout) {

  /** Default per-request timeout when none is specified. */
  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

  public HttpRequestSpec {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(method, "method");
    Objects.requireNonNull(url, "url");
    queryParams = List.copyOf(Objects.requireNonNull(queryParams, "queryParams"));
    headers = List.copyOf(Objects.requireNonNull(headers, "headers"));
    Objects.requireNonNull(auth, "auth");
    Objects.requireNonNull(body, "body");
    Objects.requireNonNull(timeout, "timeout");
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("timeout must be positive");
    }
  }

  /** Creates a new untitled GET request with empty URL, parameters, headers, no auth, and no body. */
  public static HttpRequestSpec untitled() {
    return new HttpRequestSpec(
        UUID.randomUUID(),
        "New Request",
        HttpMethod.GET,
        "",
        List.of(),
        List.of(),
        RequestAuth.NONE,
        RequestBody.NONE,
        DEFAULT_TIMEOUT);
  }

  public HttpRequestSpec withId(UUID next) {
    return new HttpRequestSpec(next, name, method, url, queryParams, headers, auth, body, timeout);
  }

  public HttpRequestSpec withMethod(HttpMethod next) {
    return new HttpRequestSpec(id, name, next, url, queryParams, headers, auth, body, timeout);
  }

  public HttpRequestSpec withUrl(String next) {
    return new HttpRequestSpec(id, name, method, next, queryParams, headers, auth, body, timeout);
  }

  public HttpRequestSpec withName(String next) {
    return new HttpRequestSpec(id, next, method, url, queryParams, headers, auth, body, timeout);
  }

  public HttpRequestSpec withQueryParams(List<KeyValue> next) {
    return new HttpRequestSpec(id, name, method, url, next, headers, auth, body, timeout);
  }

  public HttpRequestSpec withHeaders(List<KeyValue> next) {
    return new HttpRequestSpec(id, name, method, url, queryParams, next, auth, body, timeout);
  }

  public HttpRequestSpec withAuth(RequestAuth next) {
    return new HttpRequestSpec(id, name, method, url, queryParams, headers, next, body, timeout);
  }

  public HttpRequestSpec withBody(RequestBody next) {
    return new HttpRequestSpec(id, name, method, url, queryParams, headers, auth, next, timeout);
  }
}
