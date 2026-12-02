package dev.hoori.api.services.http;

import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.HttpResponseData;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import dev.hoori.api.core.model.VariableResolver;
import dev.hoori.api.core.service.RequestExecutionService;
import dev.hoori.api.core.service.ServiceException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * {@link RequestExecutionService} backed by JDK's {@link HttpClient}. Supports {@code {{variable}}}
 * interpolation, query parameter encoding, authentication (Bearer, Basic, API Key), JSON/Form/Raw
 * request bodies, response size guards, and true cancellation of in-flight requests.
 */
public final class JdkRequestExecutionService implements RequestExecutionService, AutoCloseable {

  /** Maximum response payload read into memory (32 MB). */
  public static final int DEFAULT_MAX_RESPONSE_BYTES = 32 << 20;

  private static final String CONTENT_TYPE = "Content-Type";
  private static final String AUTHORIZATION = "Authorization";
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);

  private final HttpClient client;
  private final int maxResponseBytes;

  public JdkRequestExecutionService() {
    this(DEFAULT_MAX_RESPONSE_BYTES);
  }

  public JdkRequestExecutionService(int maxResponseBytes) {
    if (maxResponseBytes <= 0) {
      throw new IllegalArgumentException("maxResponseBytes must be positive");
    }
    this.maxResponseBytes = maxResponseBytes;
    this.client = HttpClient.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT)
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();
  }

  @Override
  public CompletableFuture<HttpResponseData> execute(
      HttpRequestSpec request, Environment environment) {
    Objects.requireNonNull(request, "request");
    HttpRequestSpec resolved = VariableResolver.resolve(request, environment);
    HttpRequest httpRequest;
    try {
      httpRequest = buildHttpRequest(resolved);
    } catch (ServiceException invalid) {
      return CompletableFuture.failedFuture(invalid);
    }

    long startedNanos = System.nanoTime();
    CompletableFuture<HttpResponse<InputStream>> responseFuture =
        client.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofInputStream());

    CompletableFuture<HttpResponseData> result = responseFuture.handle((response, failure) -> {
      if (failure != null) {
        throw new CompletionException(unwrapFailure(failure));
      }
      try {
        byte[] body = readBounded(response.body(), maxResponseBytes);
        Duration elapsed = Duration.ofNanos(Math.max(0L, System.nanoTime() - startedNanos));
        return new HttpResponseData(
            response.statusCode(),
            extractHeaders(response),
            body,
            elapsed,
            response.uri().toString());
      } catch (ServiceException e) {
        throw new CompletionException(e);
      }
    });

    result.whenComplete((_, error) -> {
      if (error != null && result.isCancelled()) {
        responseFuture.cancel(true);
      }
    });
    return result;
  }

  @Override
  public void close() {
    client.close();
  }

  private static HttpRequest buildHttpRequest(HttpRequestSpec spec) throws ServiceException {
    List<KeyValue> effectiveParams = paramsWithAuth(spec.queryParams(), spec.auth());
    List<KeyValue> effectiveHeaders = headersWithAuth(spec.headers(), spec.auth());

    URI uri = buildUri(spec.url(), effectiveParams);
    var builder = HttpRequest.newBuilder(uri).timeout(spec.timeout());
    boolean hasContentType = applyHeaders(builder, effectiveHeaders);

    HttpRequest.BodyPublisher publisher = buildBody(spec.body(), builder, hasContentType);
    try {
      builder.method(spec.method().name(), publisher);
      return builder.build();
    } catch (IllegalArgumentException e) {
      throw new ServiceException("Invalid HTTP request configuration: " + e.getMessage(), e);
    }
  }

  private static List<KeyValue> paramsWithAuth(List<KeyValue> params, RequestAuth auth) {
    if (auth instanceof RequestAuth.ApiKey apiKey
        && apiKey.location() == RequestAuth.ApiKeyLocation.QUERY
        && !apiKey.name().isBlank()) {
      var merged = new ArrayList<KeyValue>(params.size() + 1);
      merged.addAll(params);
      merged.add(KeyValue.of(apiKey.name().trim(), apiKey.value()));
      return merged;
    }
    return params;
  }

  private static List<KeyValue> headersWithAuth(List<KeyValue> headers, RequestAuth auth) {
    return switch (auth) {
      case RequestAuth.None _ -> headers;
      case RequestAuth.Bearer bearer -> {
        if (bearer.token().isEmpty()) {
          yield headers;
        }
        yield appendHeaderIfAbsent(headers, AUTHORIZATION, "Bearer " + bearer.token());
      }
      case RequestAuth.Basic basic -> {
        String encoded = Base64.getEncoder()
            .encodeToString(
                (basic.username() + ":" + basic.password()).getBytes(StandardCharsets.UTF_8));
        yield appendHeaderIfAbsent(headers, AUTHORIZATION, "Basic " + encoded);
      }
      case RequestAuth.ApiKey apiKey -> {
        if (apiKey.location() != RequestAuth.ApiKeyLocation.HEADER
            || apiKey.name().isBlank()) {
          yield headers;
        }
        yield appendHeaderIfAbsent(headers, apiKey.name().trim(), apiKey.value());
      }
    };
  }

  private static List<KeyValue> appendHeaderIfAbsent(
      List<KeyValue> headers, String name, String value) {
    for (var existing : headers) {
      if (existing.enabled() && existing.name().trim().equalsIgnoreCase(name)) {
        return headers;
      }
    }
    var merged = new ArrayList<KeyValue>(headers.size() + 1);
    merged.addAll(headers);
    merged.add(KeyValue.of(name, value));
    return merged;
  }

  private static HttpRequest.BodyPublisher buildBody(
      RequestBody body, HttpRequest.Builder builder, boolean hasContentType) {
    return switch (body) {
      case RequestBody.None _ -> HttpRequest.BodyPublishers.noBody();
      case RequestBody.Json json -> {
        if (!hasContentType) {
          builder.header(CONTENT_TYPE, RequestBody.Json.CONTENT_TYPE);
        }
        yield HttpRequest.BodyPublishers.ofString(json.content(), StandardCharsets.UTF_8);
      }
      case RequestBody.FormUrlEncoded form -> {
        if (!hasContentType) {
          builder.header(CONTENT_TYPE, RequestBody.FormUrlEncoded.CONTENT_TYPE);
        }
        yield HttpRequest.BodyPublishers.ofString(
            encodePairs(form.fields()), StandardCharsets.UTF_8);
      }
      case RequestBody.Raw raw -> {
        if (!hasContentType && !raw.contentType().isBlank()) {
          builder.header(CONTENT_TYPE, raw.contentType());
        }
        yield HttpRequest.BodyPublishers.ofString(raw.content(), StandardCharsets.UTF_8);
      }
    };
  }

  private static URI buildUri(String rawUrl, List<KeyValue> queryParams) throws ServiceException {
    String trimmed = rawUrl.trim();
    if (trimmed.isEmpty()) {
      throw new ServiceException("Request URL must not be empty.");
    }
    String withParams = appendQueryParams(trimmed, queryParams);
    URI uri;
    try {
      uri = URI.create(withParams);
    } catch (IllegalArgumentException e) {
      throw new ServiceException("Invalid request URL.", e);
    }
    String scheme = uri.getScheme();
    if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
      throw new ServiceException("URL must start with http:// or https://.");
    }
    if (uri.getHost() == null || uri.getHost().isBlank()) {
      throw new ServiceException("Request URL is missing a host.");
    }
    return uri;
  }

  private static String appendQueryParams(String url, List<KeyValue> params) {
    String encoded = encodePairs(params);
    if (encoded.isEmpty()) {
      return url;
    }
    int fragmentIndex = url.indexOf('#');
    String base = fragmentIndex >= 0 ? url.substring(0, fragmentIndex) : url;
    String fragment = fragmentIndex >= 0 ? url.substring(fragmentIndex) : "";
    char separator = base.indexOf('?') >= 0 ? '&' : '?';
    return base + separator + encoded + fragment;
  }

  private static String encodePairs(List<KeyValue> pairs) {
    if (pairs.isEmpty()) {
      return "";
    }
    var encoded = new StringBuilder();
    for (var pair : pairs) {
      if (pair.enabled() && !pair.name().isEmpty()) {
        if (!encoded.isEmpty()) {
          encoded.append('&');
        }
        encoded
            .append(URLEncoder.encode(pair.name(), StandardCharsets.UTF_8))
            .append('=')
            .append(URLEncoder.encode(pair.value(), StandardCharsets.UTF_8));
      }
    }
    return encoded.toString();
  }

  private static boolean applyHeaders(HttpRequest.Builder builder, List<KeyValue> headers)
      throws ServiceException {
    boolean hasContentType = false;
    for (var header : headers) {
      if (!header.enabled() || header.name().isBlank()) {
        continue;
      }
      String name = header.name().trim();
      if (CONTENT_TYPE.equalsIgnoreCase(name)) {
        hasContentType = true;
      }
      try {
        builder.header(name, header.value());
      } catch (IllegalArgumentException e) {
        throw new ServiceException("Invalid header '" + name + "': " + e.getMessage(), e);
      }
    }
    return hasContentType;
  }

  private static List<KeyValue> extractHeaders(HttpResponse<?> response) {
    var result = new ArrayList<KeyValue>();
    response.headers().map().forEach((name, values) -> {
      for (String value : values) {
        result.add(KeyValue.of(name, value));
      }
    });
    return List.copyOf(result);
  }

  private static byte[] readBounded(InputStream stream, int maxBytes) throws ServiceException {
    try (stream) {
      var out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int total = 0;
      int read;
      while ((read = stream.read(buffer)) != -1) {
        total += read;
        if (total > maxBytes) {
          throw new ServiceException(String.format(
              Locale.ROOT, "Response body exceeded the %d MB limit.", Math.max(1, maxBytes >> 20)));
        }
        out.write(buffer, 0, read);
      }
      return out.toByteArray();
    } catch (IOException e) {
      throw new ServiceException("Failed to read response body: " + e.getMessage(), e);
    }
  }

  private static ServiceException unwrapFailure(Throwable failure) {
    Throwable cause = failure instanceof CompletionException && failure.getCause() != null
        ? failure.getCause()
        : failure;
    if (cause instanceof ServiceException se) {
      return se;
    }
    String detail = cause.getMessage();
    String message = detail == null || detail.isBlank()
        ? cause.getClass().getSimpleName()
        : cause.getClass().getSimpleName() + ": " + detail;
    return new ServiceException("Request failed: " + message, cause);
  }
}
