package dev.hoori.api.services.secret;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.hoori.api.core.secret.Keyring;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlatformKeyringTest {

  @Test
  void unsupportedPlatformReturnsUnavailable() {
    Keyring result = PlatformKeyring.find("Mac OS X", "aarch64");
    var unavailable = assertInstanceOf(Keyring.Unavailable.class, result);
    assertEquals(Keyring.Reason.UNSUPPORTED_PLATFORM, unavailable.reason());
  }

  @Test
  void linuxUtf8EncodingRoundTripsAndRejectsNul() throws IOException {
    try (Arena arena = Arena.ofConfined()) {
      char[] secret = "p@ss-ü-🔐".toCharArray();
      var segment = LinuxSecretService.utf8(secret, arena);
      var bytes = LinuxSecretService.cString(segment);
      assertArrayEquals(secret, LinuxSecretService.fromUtf8(bytes));
      assertThrows(
          IllegalArgumentException.class,
          () -> LinuxSecretService.utf8(new char[] {'a', '\0', 'b'}, arena));
    }
    UUID id = UUID.randomUUID();
    assertEquals("HooriAPI " + id, LinuxSecretService.label(id));
  }

  @Test
  void windowsUtf16EncodingRoundTripsAndStructSizeMatchesX64() throws IOException {
    assertEquals(80, WindowsCredentials.CREDENTIAL.byteSize());
    try (Arena arena = Arena.ofConfined()) {
      char[] secret = "token-€-123".toCharArray();
      var blob = WindowsCredentials.utf16(secret, arena);
      assertArrayEquals(secret, WindowsCredentials.fromUtf16(blob));
    }
    UUID id = UUID.randomUUID();
    assertEquals("HooriAPI:" + id, WindowsCredentials.target(id));
  }
}
