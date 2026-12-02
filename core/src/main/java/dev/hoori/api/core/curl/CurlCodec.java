package dev.hoori.api.core.curl;

import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Parses POSIX shell {@code curl} commands into {@link HttpRequestSpec}s and formats requests back
 * into copyable {@code curl} commands.
 */
public final class CurlCodec {

  private static final String CONTENT_TYPE = "Content-Type";
  private static final String AUTHORIZATION = "Authorization";

  private static final Set<String> IGNORED_VALUE_FLAGS = Set.of(
      "-o",
      "--output",
      "--connect-timeout",
      "-m",
      "--max-time",
      "--cacert",
      "--cert",
      "--key",
      "-x",
      "--proxy",
      "-A",
      "--user-agent",
      "-e",
      "--referer",
      "-b",
      "--cookie",
      "-c",
      "--cookie-jar",
      "--resolve");

  private CurlCodec() {}

  /** Returns true when {@code text} starts with a {@code curl} invocation (ignoring whitespace). */
  public static boolean looksLikeCurl(String text) {
    if (text == null) {
      return false;
    }
    String trimmed = text.trim();
    if (trimmed.length() < 5) {
      return false;
    }
    String prefix = trimmed.substring(0, 4);
    char after = trimmed.charAt(4);
    return "curl".equalsIgnoreCase(prefix) && Character.isWhitespace(after);
  }

  /**
   * Parses a {@code curl} command into an {@link HttpRequestSpec}.
   *
   * @throws IllegalArgumentException if the command is empty, has unclosed quotes, or lacks a URL
   */
  public static HttpRequestSpec parse(String command) {
    Objects.requireNonNull(command, "command");
    List<String> tokens = tokenize(command);
    if (tokens.isEmpty()) {
      throw new IllegalArgumentException("cURL command is empty.");
    }
    int start = "curl".equalsIgnoreCase(tokens.getFirst()) ? 1 : 0;
    return parseTokens(tokens, start);
  }

  /** Formats {@code spec} into a POSIX-safe multi-line {@code curl} command. */
  public static String format(HttpRequestSpec spec) {
    Objects.requireNonNull(spec, "spec");
    var parts = new ArrayList<String>();
    parts.add("curl");

    if (spec.method() != HttpMethod.GET || !(spec.body() instanceof RequestBody.None)) {
      parts.add("-X " + spec.method().name());
    }

    String effectiveUrl = buildExportUrl(spec);
    parts.add(shellQuote(effectiveUrl));

    boolean hasContentType = false;
    boolean hasAuthorization = false;
    for (var header : spec.headers()) {
      if (!header.enabled() || header.name().isBlank()) {
        continue;
      }
      String name = header.name().trim();
      if (CONTENT_TYPE.equalsIgnoreCase(name)) {
        hasContentType = true;
      }
      if (AUTHORIZATION.equalsIgnoreCase(name)) {
        hasAuthorization = true;
      }
      parts.add("-H " + shellQuote(name + ": " + header.value()));
    }

    appendAuthFlags(parts, spec.auth(), hasAuthorization);
    appendBodyFlags(parts, spec.body(), hasContentType);
    return String.join(" \\\n  ", parts);
  }

  private static String buildExportUrl(HttpRequestSpec spec) {
    var params = new ArrayList<>(spec.queryParams());
    if (spec.auth() instanceof RequestAuth.ApiKey apiKey
        && apiKey.location() == RequestAuth.ApiKeyLocation.QUERY
        && !apiKey.name().isBlank()) {
      params.add(KeyValue.of(apiKey.name().trim(), apiKey.value()));
    }
    String raw = spec.url().trim();
    if (params.isEmpty()) {
      return raw;
    }
    var query = new StringBuilder();
    for (var param : params) {
      if (param.enabled() && !param.name().isEmpty()) {
        if (!query.isEmpty()) {
          query.append('&');
        }
        query
            .append(URLEncoder.encode(param.name(), StandardCharsets.UTF_8))
            .append('=')
            .append(URLEncoder.encode(param.value(), StandardCharsets.UTF_8));
      }
    }
    if (query.isEmpty()) {
      return raw;
    }
    char sep = raw.indexOf('?') >= 0 ? '&' : '?';
    return raw + sep + query;
  }

  private static void appendAuthFlags(
      List<String> parts, RequestAuth auth, boolean hasAuthorization) {
    switch (auth) {
      case RequestAuth.None _ -> {
        // No auth flags needed.
      }
      case RequestAuth.Bearer bearer -> {
        if (!hasAuthorization && !bearer.token().isEmpty()) {
          parts.add("-H " + shellQuote(AUTHORIZATION + ": Bearer " + bearer.token()));
        }
      }
      case RequestAuth.Basic basic -> {
        if (!hasAuthorization) {
          parts.add("-u " + shellQuote(basic.username() + ":" + basic.password()));
        }
      }
      case RequestAuth.ApiKey apiKey -> {
        if (apiKey.location() == RequestAuth.ApiKeyLocation.HEADER
            && !apiKey.name().isBlank()) {
          parts.add("-H " + shellQuote(apiKey.name().trim() + ": " + apiKey.value()));
        }
      }
    }
  }

  private static void appendBodyFlags(
      List<String> parts, RequestBody body, boolean hasContentType) {
    switch (body) {
      case RequestBody.None _ -> {
        // No body flags needed.
      }
      case RequestBody.Json json -> {
        if (!hasContentType) {
          parts.add("-H " + shellQuote(CONTENT_TYPE + ": " + RequestBody.Json.CONTENT_TYPE));
        }
        parts.add("--data-raw " + shellQuote(json.content()));
      }
      case RequestBody.FormUrlEncoded form -> {
        for (var field : form.fields()) {
          if (field.enabled() && !field.name().isEmpty()) {
            parts.add("--data-urlencode " + shellQuote(field.name() + "=" + field.value()));
          }
        }
      }
      case RequestBody.Raw raw -> {
        if (!hasContentType && !raw.contentType().isBlank()) {
          parts.add("-H " + shellQuote(CONTENT_TYPE + ": " + raw.contentType()));
        }
        parts.add("--data-raw " + shellQuote(raw.content()));
      }
    }
  }

  private static HttpRequestSpec parseTokens(List<String> tokens, int start) {
    HttpMethod explicitMethod = null;
    boolean forceGet = false;
    String rawUrl = null;
    var headers = new ArrayList<KeyValue>();
    var dataParts = new ArrayList<String>();
    var urlEncodedParts = new ArrayList<String>();
    RequestAuth auth = RequestAuth.NONE;

    int i = start;
    while (i < tokens.size()) {
      String token = tokens.get(i);
      if ("-X".equals(token) || "--request".equals(token)) {
        explicitMethod = parseMethod(nextValue(tokens, ++i, token));
      } else if ("--url".equals(token)) {
        rawUrl = nextValue(tokens, ++i, token);
      } else if ("-H".equals(token) || "--header".equals(token)) {
        auth = consumeHeader(nextValue(tokens, ++i, token), headers, auth);
      } else if ("-u".equals(token) || "--user".equals(token)) {
        auth = parseBasicPair(nextValue(tokens, ++i, token));
      } else if ("-d".equals(token)
          || "--data".equals(token)
          || "--data-raw".equals(token)
          || "--data-binary".equals(token)
          || "--data-ascii".equals(token)) {
        dataParts.add(nextValue(tokens, ++i, token));
      } else if ("--data-urlencode".equals(token)) {
        urlEncodedParts.add(nextValue(tokens, ++i, token));
      } else if ("-G".equals(token) || "--get".equals(token)) {
        forceGet = true;
      } else if ("-I".equals(token) || "--head".equals(token)) {
        explicitMethod = HttpMethod.HEAD;
      } else if (IGNORED_VALUE_FLAGS.contains(token)) {
        i++;
      } else if (!token.startsWith("-") && rawUrl == null) {
        rawUrl = token;
      }
      i++;
    }

    if (rawUrl == null || rawUrl.isBlank()) {
      throw new IllegalArgumentException("cURL command does not contain a URL.");
    }

    var queryParams = new ArrayList<KeyValue>();
    String baseUrl = splitQueryParams(rawUrl, queryParams);

    RequestBody body;
    if (forceGet) {
      appendFormPairs(dataParts, queryParams);
      appendFormPairs(urlEncodedParts, queryParams);
      body = RequestBody.NONE;
    } else {
      body = buildParsedBody(dataParts, urlEncodedParts, headers);
    }

    HttpMethod method = forceGet
        ? HttpMethod.GET
        : explicitMethod != null
            ? explicitMethod
            : (body instanceof RequestBody.None ? HttpMethod.GET : HttpMethod.POST);

    return new HttpRequestSpec(
        UUID.randomUUID(),
        deriveName(baseUrl),
        method,
        baseUrl,
        queryParams,
        headers,
        auth,
        body,
        HttpRequestSpec.DEFAULT_TIMEOUT);
  }

  private static RequestAuth consumeHeader(
      String rawHeader, List<KeyValue> headers, RequestAuth currentAuth) {
    int colon = rawHeader.indexOf(':');
    if (colon <= 0) {
      return currentAuth;
    }
    String name = rawHeader.substring(0, colon).trim();
    String value = rawHeader.substring(colon + 1).trim();
    if (AUTHORIZATION.equalsIgnoreCase(name) && currentAuth instanceof RequestAuth.None) {
      String lower = value.toLowerCase(Locale.ROOT);
      if (lower.startsWith("bearer ")) {
        return new RequestAuth.Bearer(value.substring(7).trim());
      }
      if (lower.startsWith("basic ")) {
        try {
          String decoded = new String(
              Base64.getDecoder().decode(value.substring(6).trim()), StandardCharsets.UTF_8);
          return parseBasicPair(decoded);
        } catch (IllegalArgumentException _) {
          // Keep as plain header if not valid Base64.
        }
      }
    }
    headers.add(KeyValue.of(name, value));
    return currentAuth;
  }

  private static RequestAuth.Basic parseBasicPair(String pair) {
    int colon = pair.indexOf(':');
    if (colon < 0) {
      return new RequestAuth.Basic(pair, "");
    }
    return new RequestAuth.Basic(pair.substring(0, colon), pair.substring(colon + 1));
  }

  private static RequestBody buildParsedBody(
      List<String> dataParts, List<String> urlEncodedParts, List<KeyValue> headers) {
    if (dataParts.isEmpty() && urlEncodedParts.isEmpty()) {
      return RequestBody.NONE;
    }
    String contentType = findContentType(headers);
    if (!urlEncodedParts.isEmpty() && dataParts.isEmpty()) {
      var fields = new ArrayList<KeyValue>();
      appendFormPairs(urlEncodedParts, fields);
      return new RequestBody.FormUrlEncoded(fields);
    }
    String joined = String.join("&", dataParts);
    if (contentType != null
        && contentType.toLowerCase(Locale.ROOT).contains("application/x-www-form-urlencoded")) {
      var fields = new ArrayList<KeyValue>();
      appendFormPairs(dataParts, fields);
      appendFormPairs(urlEncodedParts, fields);
      return new RequestBody.FormUrlEncoded(fields);
    }
    String trimmed = joined.trim();
    boolean looksJson =
        (contentType != null && contentType.toLowerCase(Locale.ROOT).contains("json"))
            || (contentType == null
                && ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                    || (trimmed.startsWith("[") && trimmed.endsWith("]"))));
    if (looksJson) {
      return new RequestBody.Json(joined);
    }
    return new RequestBody.Raw(
        contentType == null ? RequestBody.Raw.DEFAULT_CONTENT_TYPE : contentType, joined);
  }

  private static String findContentType(List<KeyValue> headers) {
    for (var header : headers) {
      if (header.enabled() && CONTENT_TYPE.equalsIgnoreCase(header.name())) {
        return header.value();
      }
    }
    return null;
  }

  private static String splitQueryParams(String rawUrl, List<KeyValue> outParams) {
    int q = rawUrl.indexOf('?');
    if (q < 0) {
      return rawUrl;
    }
    int hash = rawUrl.indexOf('#', q);
    String base = rawUrl.substring(0, q);
    String query = hash >= 0 ? rawUrl.substring(q + 1, hash) : rawUrl.substring(q + 1);
    String fragment = hash >= 0 ? rawUrl.substring(hash) : "";
    for (String pair : query.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String key = decodeUrl(eq >= 0 ? pair.substring(0, eq) : pair);
      String value = decodeUrl(eq >= 0 ? pair.substring(eq + 1) : "");
      outParams.add(KeyValue.of(key, value));
    }
    return base + fragment;
  }

  private static void appendFormPairs(List<String> parts, List<KeyValue> out) {
    for (String part : parts) {
      for (String pair : part.split("&")) {
        if (pair.isEmpty()) {
          continue;
        }
        int eq = pair.indexOf('=');
        String key = decodeUrl(eq >= 0 ? pair.substring(0, eq) : pair);
        String value = decodeUrl(eq >= 0 ? pair.substring(eq + 1) : "");
        out.add(KeyValue.of(key, value));
      }
    }
  }

  private static String decodeUrl(String raw) {
    try {
      return URLDecoder.decode(raw, StandardCharsets.UTF_8);
    } catch (IllegalArgumentException _) {
      return raw;
    }
  }

  private static HttpMethod parseMethod(String raw) {
    try {
      return HttpMethod.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException _) {
      throw new IllegalArgumentException("Unsupported HTTP method in cURL: " + raw);
    }
  }

  private static String nextValue(List<String> tokens, int index, String flag) {
    if (index >= tokens.size()) {
      throw new IllegalArgumentException("Missing value after " + flag + ".");
    }
    return tokens.get(index);
  }

  private static String deriveName(String url) {
    try {
      URI uri = URI.create(url);
      String path = uri.getPath();
      if (path != null && !path.isBlank() && !"/".equals(path)) {
        return path;
      }
    } catch (IllegalArgumentException _) {
      // Fallback to raw URL.
    }
    return url;
  }

  private static String shellQuote(String value) {
    return "'" + value.replace("'", "'\\''") + "'";
  }

  /** POSIX-style shell tokenizer supporting single/double quotes and backslash line continuations. */
  static List<String> tokenize(String command) {
    var tokens = new ArrayList<String>();
    var current = new StringBuilder();
    boolean inToken = false;
    int len = command.length();
    int i = 0;

    while (i < len) {
      char c = command.charAt(i);
      if (c == '\\'
          && i + 1 < len
          && (command.charAt(i + 1) == '\n' || command.charAt(i + 1) == '\r')) {
        i +=
            (command.charAt(i + 1) == '\r' && i + 2 < len && command.charAt(i + 2) == '\n') ? 3 : 2;
      } else if (Character.isWhitespace(c)) {
        if (inToken) {
          tokens.add(current.toString());
          current.setLength(0);
          inToken = false;
        }
        i++;
      } else if (c == '\'') {
        inToken = true;
        i = readSingleQuoted(command, i + 1, current);
      } else if (c == '$' && i + 1 < len && command.charAt(i + 1) == '\'') {
        inToken = true;
        i = readAnsiQuoted(command, i + 2, current);
      } else if (c == '"') {
        inToken = true;
        i = readDoubleQuoted(command, i + 1, current);
      } else if (c == '\\' && i + 1 < len) {
        inToken = true;
        current.append(command.charAt(i + 1));
        i += 2;
      } else {
        inToken = true;
        current.append(c);
        i++;
      }
    }
    if (inToken) {
      tokens.add(current.toString());
    }
    return tokens;
  }

  private static int readSingleQuoted(String text, int index, StringBuilder out) {
    int end = text.indexOf('\'', index);
    if (end < 0) {
      throw new IllegalArgumentException("Unclosed single quote in cURL command.");
    }
    out.append(text, index, end);
    return end + 1;
  }

  private static int readAnsiQuoted(String text, int index, StringBuilder out) {
    int len = text.length();
    int i = index;
    while (i < len) {
      char c = text.charAt(i);
      if (c == '\'') {
        return i + 1;
      }
      if (c == '\\' && i + 1 < len) {
        char next = text.charAt(i + 1);
        out.append(
            switch (next) {
              case 'n' -> '\n';
              case 'r' -> '\r';
              case 't' -> '\t';
              default -> next;
            });
        i += 2;
      } else {
        out.append(c);
        i++;
      }
    }
    throw new IllegalArgumentException("Unclosed $'...' quote in cURL command.");
  }

  private static int readDoubleQuoted(String text, int index, StringBuilder out) {
    int len = text.length();
    int i = index;
    while (i < len) {
      char c = text.charAt(i);
      if (c == '"') {
        return i + 1;
      }
      if (c == '\\' && i + 1 < len) {
        char next = text.charAt(i + 1);
        if (next == '"' || next == '\\' || next == '$' || next == '`') {
          out.append(next);
          i += 2;
        } else if (next == '\n') {
          i += 2;
        } else {
          out.append(c);
          i++;
        }
      } else {
        out.append(c);
        i++;
      }
    }
    throw new IllegalArgumentException("Unclosed double quote in cURL command.");
  }
}
