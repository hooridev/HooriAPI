package dev.hoori.api.core.secret;

import java.util.Objects;

/** Availability of the platform keyring for persisting secret environment variables. */
public sealed interface Keyring permits Keyring.Available, Keyring.Unavailable {

  /** Keyring is available and ready to store secrets. */
  record Available(SecretStore store) implements Keyring {
    public Available {
      Objects.requireNonNull(store, "store");
    }
  }

  /** Keyring is unavailable; secret variables stay session-only or cannot be persisted. */
  record Unavailable(Reason reason, String detail) implements Keyring {
    public Unavailable {
      Objects.requireNonNull(reason, "reason");
      Objects.requireNonNull(detail, "detail");
    }
  }

  /** Why a platform keyring could not be opened. */
  enum Reason {
    /** Operating system or architecture is not supported. */
    UNSUPPORTED_PLATFORM,
    /** Required native keyring library is missing. */
    LIBRARY_NOT_FOUND,
    /** Native library loaded, but no desktop keyring daemon responded. */
    NO_SERVICE
  }
}
