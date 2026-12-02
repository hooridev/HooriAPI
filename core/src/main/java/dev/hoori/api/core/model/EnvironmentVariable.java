package dev.hoori.api.core.model;

import java.util.Objects;
import java.util.UUID;

/**
 * A variable defined inside an {@link Environment}. Secret variables store their value in the OS
 * keyring keyed by {@link #id()} instead of in {@code environments.json}.
 */
public record EnvironmentVariable(
    UUID id, String name, String value, boolean enabled, boolean secret) {

  public EnvironmentVariable {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(value, "value");
  }

  /** Creates an enabled, non-secret variable with a new UUID. */
  public static EnvironmentVariable plain(String name, String value) {
    return new EnvironmentVariable(UUID.randomUUID(), name, value, true, false);
  }

  /** Creates an enabled secret variable with a new UUID. */
  public static EnvironmentVariable secret(String name, String value) {
    return new EnvironmentVariable(UUID.randomUUID(), name, value, true, true);
  }

  /** Returns a copy with an updated value. */
  public EnvironmentVariable withValue(String next) {
    return new EnvironmentVariable(id, name, next, enabled, secret);
  }

  /** Returns a copy with an updated name. */
  public EnvironmentVariable withName(String next) {
    return new EnvironmentVariable(id, next, value, enabled, secret);
  }

  /** Returns a copy with an updated enabled flag. */
  public EnvironmentVariable withEnabled(boolean next) {
    return new EnvironmentVariable(id, name, value, next, secret);
  }

  /** Returns a copy with an updated secret flag. */
  public EnvironmentVariable withSecret(boolean next) {
    return new EnvironmentVariable(id, name, value, enabled, next);
  }
}
