package dev.hoori.api.services.secret;

import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.secret.Keyring.Reason;
import dev.hoori.api.core.secret.Keyring.Unavailable;
import java.util.Objects;

/** Discovers the platform keyring using FFM bindings (no JNI or JNA). */
public final class PlatformKeyring {

  private PlatformKeyring() {}

  /** Probes the keyring of the current operating system and architecture. */
  public static Keyring find() {
    return find(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
  }

  /** Probes the keyring for the specified operating system and architecture names. */
  public static Keyring find(String osName, String osArch) {
    Objects.requireNonNull(osName, "osName");
    Objects.requireNonNull(osArch, "osArch");
    if (!"amd64".equals(osArch)) {
      return new Unavailable(Reason.UNSUPPORTED_PLATFORM, osName + " on " + osArch);
    }
    if (osName.startsWith("Windows")) {
      return WindowsCredentials.open();
    }
    if ("Linux".equals(osName)) {
      return LinuxSecretService.open(LinuxSecretService.LIBRARY);
    }
    return new Unavailable(Reason.UNSUPPORTED_PLATFORM, osName + " on " + osArch);
  }
}
