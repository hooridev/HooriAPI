package dev.hoori.api.core.model;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Parsed representation of a {@code Set-Cookie} HTTP response header.
 *
 * @param name cookie name
 * @param value cookie value
 * @param domain optional {@code Domain} attribute (empty when omitted)
 * @param path optional {@code Path} attribute (empty when omitted)
 * @param expires optional {@code Expires} or {@code Max-Age} string (empty when omitted)
 * @param httpOnly whether the {@code HttpOnly} flag was set
 * @param secure whether the {@code Secure} flag was set
 * @param sameSite optional {@code SameSite} value (empty when omitted)
 */
public record ResponseCookie(
    String name,
    String value,
    String domain,
    String path,
    String expires,
    boolean httpOnly,
    boolean secure,
    String sameSite) {

  public ResponseCookie {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(domain, "domain");
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(expires, "expires");
    Objects.requireNonNull(sameSite, "sameSite");
  }

  /** Parses a {@code Set-Cookie} header value, returning empty if it lacks a valid {@code name=value} pair. */
  public static Optional<ResponseCookie> parse(String headerValue) {
    if (headerValue == null || headerValue.isBlank()) {
      return Optional.empty();
    }
    String[] parts = headerValue.split(";");
    int eq = parts[0].indexOf('=');
    if (eq <= 0) {
      return Optional.empty();
    }
    String name = parts[0].substring(0, eq).trim();
    if (name.isEmpty()) {
      return Optional.empty();
    }
    String value = parts[0].substring(eq + 1).trim();
    String domain = "";
    String path = "";
    String expires = "";
    boolean httpOnly = false;
    boolean secure = false;
    String sameSite = "";

    for (int i = 1; i < parts.length; i++) {
      String attr = parts[i].trim();
      if (attr.isEmpty()) {
        continue;
      }
      int attrEq = attr.indexOf('=');
      String attrName = (attrEq >= 0 ? attr.substring(0, attrEq) : attr).trim();
      String attrVal = attrEq >= 0 ? attr.substring(attrEq + 1).trim() : "";
      switch (attrName.toLowerCase(Locale.ROOT)) {
        case "domain" -> domain = attrVal;
        case "path" -> path = attrVal;
        case "expires" -> {
          if (expires.isEmpty()) {
            expires = attrVal;
          }
        }
        case "max-age" -> expires = "Max-Age=" + attrVal;
        case "httponly" -> httpOnly = true;
        case "secure" -> secure = true;
        case "samesite" -> sameSite = attrVal;
        default -> {
          // Ignore unknown cookie extensions.
        }
      }
    }
    return Optional.of(
        new ResponseCookie(name, value, domain, path, expires, httpOnly, secure, sameSite));
  }
}
