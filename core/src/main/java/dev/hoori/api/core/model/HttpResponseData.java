package dev.hoori.api.core.model;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable result of an executed HTTP request.
 *
 * @param statusCode HTTP status code returned by the server
 * @param headers response headers in received order
 * @param body raw response bytes (defensively copied)
 * @param duration total round-trip elapsed time
 * @param finalUrl resolved URI after redirects
 */
public record HttpResponseData(
    int statusCode, List<KeyValue> headers, byte[] body, Duration duration, String finalUrl) {

  public HttpResponseData {
    headers = List.copyOf(Objects.requireNonNull(headers, "headers"));
    body = Objects.requireNonNull(body, "body").clone();
    Objects.requireNonNull(duration, "duration");
    Objects.requireNonNull(finalUrl, "finalUrl");
  }

  @Override
  public byte[] body() {
    return body.clone();
  }

  /** Number of bytes in the response payload. */
  public long sizeBytes() {
    return body.length;
  }

  /** Decodes the response body as UTF-8 text. */
  public String bodyText() {
    return new String(body, StandardCharsets.UTF_8);
  }

  /** Finds the first response header matching {@code name} (case-insensitive). */
  public Optional<String> headerValue(String name) {
    Objects.requireNonNull(name, "name");
    for (var header : headers) {
      if (header.name().equalsIgnoreCase(name)) {
        return Optional.of(header.value());
      }
    }
    return Optional.empty();
  }

  /** Parses all {@code Set-Cookie} response headers into structured {@link ResponseCookie} items. */
  public List<ResponseCookie> cookies() {
    var result = new ArrayList<ResponseCookie>();
    for (var header : headers) {
      if ("set-cookie".equalsIgnoreCase(header.name())) {
        ResponseCookie.parse(header.value()).ifPresent(result::add);
      }
    }
    return List.copyOf(result);
  }

  /** Whether the {@code Content-Type} header indicates a JSON payload. */
  public boolean isJson() {
    return headerValue("Content-Type")
        .map(v -> v.toLowerCase(Locale.ROOT))
        .map(v -> v.contains("application/json") || v.contains("+json"))
        .orElse(false);
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof HttpResponseData that
        && statusCode == that.statusCode
        && headers.equals(that.headers)
        && Arrays.equals(body, that.body)
        && duration.equals(that.duration)
        && finalUrl.equals(that.finalUrl);
  }

  @Override
  public int hashCode() {
    int result = Objects.hash(statusCode, headers, duration, finalUrl);
    return 31 * result + Arrays.hashCode(body);
  }

  @Override
  public String toString() {
    return "HttpResponseData[statusCode="
        + statusCode
        + ", headers="
        + headers.size()
        + ", sizeBytes="
        + body.length
        + ", duration="
        + duration
        + ", finalUrl="
        + finalUrl
        + "]";
  }
}
