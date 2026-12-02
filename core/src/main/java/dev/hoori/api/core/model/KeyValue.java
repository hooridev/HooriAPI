package dev.hoori.api.core.model;

import java.util.Objects;

/**
 * A named value that can be toggled on or off, used for HTTP headers, query parameters, and
 * environment variables.
 */
public record KeyValue(String name, String value, boolean enabled) {

  public KeyValue {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(value, "value");
  }

  /** Creates an enabled key-value entry. */
  public static KeyValue of(String name, String value) {
    return new KeyValue(name, value, true);
  }
}
