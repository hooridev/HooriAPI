package dev.hoori.api.core.model;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * A cookie stored in HooriAPI's local domain cookie jar.
 *
 * @param name cookie name
 * @param value cookie value
 * @param domain normalized lowercase domain (without leading dot)
 * @param hostOnly true when no {@code Domain} attribute was specified by the server
 * @param path cookie path prefix
 * @param secure true when the cookie may only be sent over HTTPS
 * @param httpOnly whether the {@code HttpOnly} flag was set
 * @param expiresAt expiration instant, or null for session cookies
 */
public record CookieJarEntry(
    String name,
    String value,
    String domain,
    boolean hostOnly,
    String path,
    boolean secure,
    boolean httpOnly,
    Instant expiresAt) {

  public CookieJarEntry {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(value, "value");
    domain = Objects.requireNonNull(domain, "domain").toLowerCase(Locale.ROOT);
    path = Objects.requireNonNull(path, "path");
    if (path.isEmpty()) {
      path = "/";
    }
  }

  /** Whether this cookie has expired at {@code now}. */
  public boolean isExpired(Instant now) {
    return expiresAt != null && !expiresAt.isAfter(now);
  }

  /** Whether this cookie matches the target scheme, host, and path at {@code now}. */
  public boolean matches(String scheme, String host, String requestPath, Instant now) {
    if (isExpired(now)) {
      return false;
    }
    if (secure && !"https".equalsIgnoreCase(scheme)) {
      return false;
    }
    if (!domainMatches(host.toLowerCase(Locale.ROOT))) {
      return false;
    }
    return pathMatches(requestPath == null || requestPath.isEmpty() ? "/" : requestPath);
  }

  /** Identity key matching RFC 6265 replacement semantics ({@code domain + path + name}). */
  public boolean sameIdentity(CookieJarEntry other) {
    return domain.equals(other.domain) && path.equals(other.path) && name.equals(other.name);
  }

  private boolean domainMatches(String host) {
    if (hostOnly) {
      return host.equals(domain);
    }
    return host.equals(domain) || host.endsWith("." + domain);
  }

  private boolean pathMatches(String requestPath) {
    if (requestPath.equals(path)) {
      return true;
    }
    if (!requestPath.startsWith(path)) {
      return false;
    }
    return path.endsWith("/") || requestPath.charAt(path.length()) == '/';
  }
}
