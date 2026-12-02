package dev.hoori.api.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AppFoldersTest {

  @Test
  void linuxUsesXdgDefaultsWhenUnset() {
    var home = Path.of("/home/alice");
    var folders = AppFolders.find("Linux", _ -> null, home);
    assertEquals(home.resolve(".config/hooriapi"), folders.config());
    assertEquals(home.resolve(".local/share/hooriapi"), folders.data());
  }

  @Test
  void linuxRespectsAbsoluteXdgVariablesAndIgnoresRelativeOnes() {
    var home = Path.of("/home/alice");
    var env = Map.of("XDG_CONFIG_HOME", "/etc/xdg-custom", "XDG_DATA_HOME", "relative/path");
    var folders = AppFolders.find("Linux", env::get, home);
    assertEquals(Path.of("/etc/xdg-custom/hooriapi"), folders.config());
    assertEquals(home.resolve(".local/share/hooriapi"), folders.data());
  }

  @Test
  void windowsUsesAppDataFolders() {
    var home = Path.of("/users/alice");
    var folders = AppFolders.find("Windows 11", _ -> null, home);
    assertEquals(home.resolve("AppData/Roaming/HooriAPI"), folders.config());
    assertEquals(home.resolve("AppData/Local/HooriAPI"), folders.data());
  }
}
