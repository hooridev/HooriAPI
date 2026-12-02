package dev.hoori.api.core.model;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pure bi-directional synchronization between an editable URL string and a request's {@link
 * KeyValue} query parameters. Disabled parameters are preserved when editing the URL string, and
 * {@code {{variable}}} placeholders remain human-readable without percent-encoding their braces.
 */
public final class UrlQuerySync {

  /** Result of parsing an edited URL string into a clean base URL and merged query parameters. */
  public record Parsed(String baseUrl, List<KeyValue> queryParams) {
    public Parsed {
      Objects.requireNonNull(baseUrl, "baseUrl");
      queryParams = List.copyOf(Objects.requireNonNull(queryParams, "queryParams"));
    }
  }

  private UrlQuerySync() {}

  /**
   * Parses {@code editedUrl} into a clean base URL (without query string) and an updated list of
   * query parameters. Any disabled parameters in {@code existingParams} are preserved at the end so
   * typing in the URL bar never silently deletes unchecked rows.
   */
  public static Parsed parse(String editedUrl, List<KeyValue> existingParams) {
    Objects.requireNonNull(editedUrl, "editedUrl");
    Objects.requireNonNull(existingParams, "existingParams");
    var disabled = new ArrayList<KeyValue>();
    for (var entry : existingParams) {
      if (!entry.enabled()) {
        disabled.add(entry);
      }
    }

    int queryStart = editedUrl.indexOf('?');
    if (queryStart < 0) {
      return new Parsed(editedUrl, disabled);
    }

    int hash = editedUrl.indexOf('#', queryStart);
    String base = editedUrl.substring(0, queryStart);
    String query =
        hash >= 0 ? editedUrl.substring(queryStart + 1, hash) : editedUrl.substring(queryStart + 1);
    String fragment = hash >= 0 ? editedUrl.substring(hash) : "";

    var merged = new ArrayList<KeyValue>();
    if (!query.isEmpty()) {
      for (String segment : query.split("&", -1)) {
        if (segment.isEmpty()) {
          continue;
        }
        int eq = segment.indexOf('=');
        String name = decodeSafe(eq >= 0 ? segment.substring(0, eq) : segment);
        String value = eq >= 0 ? decodeSafe(segment.substring(eq + 1)) : "";
        merged.add(KeyValue.of(name, value));
      }
    }
    merged.addAll(disabled);
    return new Parsed(base + fragment, merged);
  }

  /**
   * Formats a clean base URL together with all enabled query parameters for live display in the URL
   * input field. Preserves {@code #fragment} at the end.
   */
  public static String formatDisplayUrl(String baseUrl, List<KeyValue> params) {
    Objects.requireNonNull(baseUrl, "baseUrl");
    Objects.requireNonNull(params, "params");

    int hash = baseUrl.indexOf('#');
    String beforeHash = hash >= 0 ? baseUrl.substring(0, hash) : baseUrl;
    String fragment = hash >= 0 ? baseUrl.substring(hash) : "";
    int q = beforeHash.indexOf('?');
    String cleanBase = q >= 0 ? beforeHash.substring(0, q) : beforeHash;

    var query = new StringBuilder();
    for (var param : params) {
      if (!param.enabled() || param.name().isEmpty()) {
        continue;
      }
      if (!query.isEmpty()) {
        query.append('&');
      }
      query.append(escapeDisplayPart(param.name()));
      if (!param.value().isEmpty()) {
        query.append('=').append(escapeDisplayPart(param.value()));
      } else {
        query.append('=');
      }
    }
    if (query.isEmpty()) {
      return cleanBase + fragment;
    }
    return cleanBase + "?" + query + fragment;
  }

  private static String decodeSafe(String raw) {
    try {
      return URLDecoder.decode(raw, StandardCharsets.UTF_8);
    } catch (IllegalArgumentException _) {
      return raw;
    }
  }

  // Escapes only delimiters that would break query parsing while keeping {{var}} readable.
  private static String escapeDisplayPart(String value) {
    var out = new StringBuilder(value.length());
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '&' -> out.append("%26");
        case '=' -> out.append("%3D");
        case '#' -> out.append("%23");
        case ' ' -> out.append("%20");
        default -> out.append(c);
      }
    }
    return out.toString();
  }
}
