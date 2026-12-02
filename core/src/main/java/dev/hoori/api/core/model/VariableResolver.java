package dev.hoori.api.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves {@code {{variable}}} placeholders in templates and {@link HttpRequestSpec}s against an
 * {@link Environment}. Unknown variables are preserved verbatim so typos remain visible.
 */
public final class VariableResolver {

  private VariableResolver() {}

  /**
   * Substitutes {@code {{name}}} occurrences in {@code template} using {@code variables}. Leading
   * and trailing whitespace inside braces is ignored ({@code {{ baseUrl }}} matches {@code
   * baseUrl}). Substitution is single-pass so a variable's value is never re-expanded.
   */
  public static String resolve(String template, Map<String, String> variables) {
    Objects.requireNonNull(template, "template");
    Objects.requireNonNull(variables, "variables");
    if (variables.isEmpty() || !template.contains("{{")) {
      return template;
    }
    var out = new StringBuilder(template.length());
    int pos = 0;
    int len = template.length();
    while (pos < len) {
      int open = template.indexOf("{{", pos);
      if (open < 0) {
        out.append(template, pos, len);
        return out.toString();
      }
      int close = template.indexOf("}}", open + 2);
      if (close < 0) {
        out.append(template, pos, len);
        return out.toString();
      }
      out.append(template, pos, open);
      String key = template.substring(open + 2, close).trim();
      String replacement = variables.get(key);
      if (replacement != null) {
        out.append(replacement);
      } else {
        out.append(template, open, close + 2);
      }
      pos = close + 2;
    }
    return out.toString();
  }

  /** Resolves all template placeholders in {@code request} against {@code environment}. */
  public static HttpRequestSpec resolve(HttpRequestSpec request, Environment environment) {
    Objects.requireNonNull(request, "request");
    var variables = environment == null ? Map.<String, String>of() : environment.enabledVariables();
    if (variables.isEmpty()) {
      return request;
    }
    return new HttpRequestSpec(
        request.id(),
        request.name(),
        request.method(),
        resolve(request.url(), variables),
        resolveEntries(request.queryParams(), variables),
        resolveEntries(request.headers(), variables),
        resolveAuth(request.auth(), variables),
        resolveBody(request.body(), variables),
        request.timeout());
  }

  private static RequestAuth resolveAuth(RequestAuth auth, Map<String, String> variables) {
    return switch (auth) {
      case RequestAuth.None none -> none;
      case RequestAuth.Bearer bearer -> new RequestAuth.Bearer(resolve(bearer.token(), variables));
      case RequestAuth.Basic basic ->
        new RequestAuth.Basic(
            resolve(basic.username(), variables), resolve(basic.password(), variables));
      case RequestAuth.ApiKey apiKey ->
        new RequestAuth.ApiKey(
            resolve(apiKey.name(), variables),
            resolve(apiKey.value(), variables),
            apiKey.location());
    };
  }

  private static RequestBody resolveBody(RequestBody body, Map<String, String> variables) {
    return switch (body) {
      case RequestBody.None none -> none;
      case RequestBody.Json json -> new RequestBody.Json(resolve(json.content(), variables));
      case RequestBody.FormUrlEncoded form ->
        new RequestBody.FormUrlEncoded(resolveEntries(form.fields(), variables));
      case RequestBody.Raw raw ->
        new RequestBody.Raw(
            resolve(raw.contentType(), variables), resolve(raw.content(), variables));
    };
  }

  private static List<KeyValue> resolveEntries(
      List<KeyValue> entries, Map<String, String> variables) {
    if (entries.isEmpty()) {
      return entries;
    }
    var resolved = new ArrayList<KeyValue>(entries.size());
    for (var entry : entries) {
      resolved.add(new KeyValue(
          resolve(entry.name(), variables), resolve(entry.value(), variables), entry.enabled()));
    }
    return List.copyOf(resolved);
  }
}
