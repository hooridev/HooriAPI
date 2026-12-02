package dev.hoori.api.core.secret;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/**
 * Secrets stored under UUID keys in the operating system's keyring. Calls may block (including on
 * an OS unlock prompt) and must never run on the UI thread. Callers own the {@code char[]} arrays
 * they pass in and receive, and should overwrite them with zeros after use.
 */
public interface SecretStore {

  /** Stores or replaces the secret associated with {@code key}. */
  void store(UUID key, char[] secret) throws IOException;

  /** Reads the secret associated with {@code key}, or empty if none is stored. */
  Optional<char[]> read(UUID key) throws IOException;

  /** Deletes the secret associated with {@code key}, if present. */
  void delete(UUID key) throws IOException;
}
