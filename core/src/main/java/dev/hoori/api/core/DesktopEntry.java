package dev.hoori.api.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Writes the Linux desktop entry ({@code applications/dev.hoori.api.desktop}) for an unpacked app
 * image so HooriAPI appears in the application launcher with its icon.
 */
public final class DesktopEntry {

  /** The window identity used by the desktop environment to match windows to the entry. */
  public static final String ID = "dev.hoori.api";

  private DesktopEntry() {}

  /**
   * Writes or updates the desktop entry when running on Linux from a {@code jpackage} app image.
   *
   * @param osName operating system name as reported by {@code os.name}
   * @param launcher path to the bundled launcher ({@code jpackage.app-path}), or null outside an
   *     app image
   * @param folders user folders beside whose data directory the desktop entry is written
   * @return {@code true} if the file was created or updated
   */
  public static boolean write(String osName, String launcher, AppFolders folders)
      throws IOException {
    if (!"Linux".equals(osName)
        || launcher == null
        || launcher.chars().anyMatch(c -> c == '=' || c == '%' || Character.isISOControl(c))) {
      return false;
    }
    var bin = Path.of(launcher).toAbsolutePath();
    var icon = bin.getParent().resolveSibling("lib").resolve("HooriAPI.png");
    var text = String.join(
        "\n",
        "[Desktop Entry]",
        "Type=Application",
        "Name=HooriAPI",
        "Comment=Local desktop API client",
        "Exec=" + escapeString(quoteArgument(bin.toString())),
        "Icon=" + escapeString(icon.toString()),
        "Terminal=false",
        "Categories=Development;Network;",
        "StartupWMClass=" + ID,
        "");
    var bytes = text.getBytes(StandardCharsets.UTF_8);
    var folder = folders.data().resolveSibling("applications");
    var file = folder.resolve(ID + ".desktop");
    if (Files.isRegularFile(file) && Arrays.equals(Files.readAllBytes(file), bytes)) {
      return false;
    }
    Files.createDirectories(folder);
    var temporary = Files.createTempFile(folder, ID + ".", ".tmp");
    try {
      Files.write(temporary, bytes);
      Files.move(
          temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temporary);
    }
    return true;
  }

  private static String quoteArgument(String value) {
    var escaped =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("`", "\\`").replace("$", "\\$");
    return "\"" + escaped + "\"";
  }

  private static String escapeString(String value) {
    return value.replace("\\", "\\\\");
  }
}
