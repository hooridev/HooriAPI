package dev.hoori.api.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CookieJarTest {

  @Test
  void storesMatchesExpiresAndAppliesDomainCookies() {
    Instant now = Instant.parse("2026-12-03T00:00:00Z");
    URI login = URI.create("https://api.example.com/v1/login");
    var setCookies = List.of(
        ResponseCookie.parse("sid=abc123; Path=/v1; Domain=example.com; Secure; Max-Age=3600")
            .orElseThrow(),
        ResponseCookie.parse("host=only; Path=/").orElseThrow(),
        ResponseCookie.parse("evil=no; Domain=other.org").orElseThrow());

    CookieJar jar = CookieJar.EMPTY.withResponseCookies(login, setCookies, now);
    assertEquals(2, jar.cookies().size());

    // Subdomain over HTTPS gets domain cookie; HTTP skips Secure cookie.
    assertEquals(
        "sid=abc123", jar.cookieHeaderFor(URI.create("https://sub.example.com/v1/items"), now));
    assertEquals("", jar.cookieHeaderFor(URI.create("http://sub.example.com/v1/items"), now));

    // Original host gets both domain + host-only cookies.
    assertEquals(
        "sid=abc123; host=only",
        jar.cookieHeaderFor(URI.create("https://api.example.com/v1/me"), now));

    // Expired cookies are ignored.
    assertEquals(
        "host=only",
        jar.cookieHeaderFor(URI.create("https://api.example.com/v1/me"), now.plusSeconds(4000)));

    // Max-Age=0 deletes the cookie.
    CookieJar afterLogout = jar.withResponseCookies(
        login,
        List.of(ResponseCookie.parse("sid=; Path=/v1; Domain=example.com; Max-Age=0")
            .orElseThrow()),
        now);
    assertEquals(1, afterLogout.cookies().size());

    // applyTo attaches Cookie header unless request already sets one.
    var req = HttpRequestSpec.untitled().withUrl("https://api.example.com/v1/me");
    var withCookies = jar.applyTo(req, Environment.EMPTY, now);
    assertTrue(withCookies.headers().stream()
        .anyMatch(h -> h.name().equals("Cookie") && h.value().equals("sid=abc123; host=only")));
  }
}
