package dev.hoori.api.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DesktopEntryTest {

  @Test
  void writesAndDeduplicatesEntryOnLinux(@TempDir Path temp) throws IOException {
    var folders = new AppFolders(temp.resolve("config/hooriapi"), temp.resolve("share/hooriapi"));
    var launcher = temp.resolve("opt/HooriAPI/bin/HooriAPI").toString();

    assertTrue(DesktopEntry.write("Linux", launcher, folders));
    var entry = temp.resolve("share/applications/dev.hoori.api.desktop");
    assertTrue(Files.isRegularFile(entry));
    String content = Files.readString(entry);
    assertTrue(content.contains("Name=HooriAPI"));
    assertTrue(content.contains("StartupWMClass=dev.hoori.api"));
    assertFalse(DesktopEntry.write("Linux", launcher, folders));
  }

  @Test
  void skipsOutsideLinuxOrWithoutLauncher(@TempDir Path temp) throws IOException {
    var folders = new AppFolders(temp.resolve("config"), temp.resolve("data"));
    assertFalse(DesktopEntry.write("Windows 11", "C:\\HooriAPI\\HooriAPI.exe", folders));
    assertFalse(DesktopEntry.write("Linux", null, folders));
    assertFalse(DesktopEntry.write("Linux", "/opt/HooriAPI%1/bin/HooriAPI", folders));
  }
}
