package dev.hoori.api.core.model;

import java.net.URI;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Immutable, domain-scoped HTTP cookie jar implementing RFC 6265 storage, expiry, and matching
 * rules.
 */
public record CookieJar(List<CookieJarEntry> cookies) {

  /** Empty cookie jar. */
  public static final CookieJar EMPTY = new CookieJar(List.of());

  public CookieJar {
    cookies = List.copyOf(Objects.requireNonNull(cookies, "cookies"));
  }

  /**
   * Returns a new {@link CookieJar} updated with {@code responseCookies} received from {@code
   * requestUri} at {@code now}. Expired cookies and {@code Max-Age<=0} deletions are pruned.
   */
  public CookieJar withResponseCookies(
      URI requestUri, List<ResponseCookie> responseCookies, Instant now) {
    Objects.requireNonNull(requestUri, "requestUri");
    Objects.requireNonNull(responseCookies, "responseCookies");
    Objects.requireNonNull(now, "now");
    if (responseCookies.isEmpty() || requestUri.getHost() == null) {
      return this;
    }
    String requestHost = requestUri.getHost().toLowerCase(Locale.ROOT);
    String defaultPath = defaultPath(requestUri.getPath());

    var next = new ArrayList<CookieJarEntry>();
    for (var existing : cookies) {
      if (!existing.isExpired(now)) {
        next.add(existing);
      }
    }

    for (var rc : responseCookies) {
      String rawDomain = rc.domain().trim().toLowerCase(Locale.ROOT);
      boolean hostOnly = rawDomain.isEmpty();
      String domain = hostOnly ? requestHost : stripLeadingDots(rawDomain);
      if (!hostOnly && !requestHost.equals(domain) && !requestHost.endsWith("." + domain)) {
        // Reject cross-domain cookies per RFC 6265.
        continue;
      }
      String path = rc.path().startsWith("/") ? rc.path() : defaultPath;
      Instant expiresAt = parseExpiry(rc.expires(), now);

      var entry = new CookieJarEntry(
          rc.name(), rc.value(), domain, hostOnly, path, rc.secure(), rc.httpOnly(), expiresAt);
      next.removeIf(existing -> existing.sameIdentity(entry));
      if (!entry.isExpired(now)) {
        next.add(entry);
      }
    }
    return new CookieJar(next);
  }

  /** Builds the {@code Cookie} header value for {@code requestUri} at {@code now}, or empty string. */
  public String cookieHeaderFor(URI requestUri, Instant now) {
    Objects.requireNonNull(requestUri, "requestUri");
    Objects.requireNonNull(now, "now");
    if (cookies.isEmpty() || requestUri.getHost() == null) {
      return "";
    }
    String scheme = requestUri.getScheme() == null ? "http" : requestUri.getScheme();
    String host = requestUri.getHost();
    String path = requestUri.getPath();

    var header = new StringBuilder();
    for (var cookie : cookies) {
      if (cookie.matches(scheme, host, path, now)) {
        if (!header.isEmpty()) {
          header.append("; ");
        }
        header.append(cookie.name()).append('=').append(cookie.value());
      }
    }
    return header.toString();
  }

  /**
   * Returns {@code request} with a matching {@code Cookie} header appended if the jar has cookies
   * for the resolved URL and the request does not already define an explicit {@code Cookie} header.
   */
  public HttpRequestSpec applyTo(HttpRequestSpec request, Environment environment, Instant now) {
    Objects.requireNonNull(request, "request");
    if (cookies.isEmpty() || hasExplicitCookieHeader(request.headers())) {
      return request;
    }
    String resolvedUrl = VariableResolver.resolve(
        request.url(), environment == null ? java.util.Map.of() : environment.enabledVariables());
    URI uri;
    try {
      uri = URI.create(resolvedUrl.trim());
    } catch (IllegalArgumentException _) {
      return request;
    }
    String headerValue = cookieHeaderFor(uri, now);
    if (headerValue.isEmpty()) {
      return request;
    }
    var merged = new ArrayList<KeyValue>(request.headers().size() + 1);
    merged.addAll(request.headers());
    merged.add(KeyValue.of("Cookie", headerValue));
    return request.withHeaders(merged);
  }

  private static boolean hasExplicitCookieHeader(List<KeyValue> headers) {
    for (var h : headers) {
      if (h.enabled() && "cookie".equalsIgnoreCase(h.name().trim())) {
        return true;
      }
    }
    return false;
  }

  private static String stripLeadingDots(String domain) {
    int i = 0;
    while (i < domain.length() && domain.charAt(i) == '.') {
      i++;
    }
    return domain.substring(i);
  }

  private static String defaultPath(String requestPath) {
    if (requestPath == null || !requestPath.startsWith("/")) {
      return "/";
    }
    int lastSlash = requestPath.lastIndexOf('/');
    return lastSlash <= 0 ? "/" : requestPath.substring(0, lastSlash);
  }

  private static Instant parseExpiry(String raw, Instant now) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    if (raw.startsWith("Max-Age=")) {
      try {
        long seconds = Long.parseLong(raw.substring("Max-Age=".length()).trim());
        return seconds <= 0 ? Instant.EPOCH : now.plusSeconds(seconds);
      } catch (NumberFormatException _) {
        return null;
      }
    }
    try {
      return ZonedDateTime.parse(raw.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
          .toInstant();
    } catch (DateTimeParseException _) {
      return null;
    }
  }
}
