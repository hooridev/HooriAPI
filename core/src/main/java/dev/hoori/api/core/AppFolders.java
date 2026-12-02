package dev.hoori.api.core;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Where HooriAPI keeps its local files: configuration (workspaces, environments) and application
 * data (history, caches). Only names the folders and creates none.
 */
public record AppFolders(Path config, Path data) {

  public AppFolders {
    Objects.requireNonNull(config, "config");
    Objects.requireNonNull(data, "data");
  }

  /** The folders for the current platform and user. */
  public static AppFolders find() {
    return find(
        System.getProperty("os.name", ""),
        System::getenv,
        Path.of(System.getProperty("user.home")));
  }

  /**
   * The folders for the given operating system name, environment lookup, and home directory. Every
   * non-Windows system follows the XDG Base Directory specification.
   */
  public static AppFolders find(String osName, UnaryOperator<String> env, Path home) {
    Objects.requireNonNull(osName, "osName");
    Objects.requireNonNull(env, "env");
    Objects.requireNonNull(home, "home");
    if (osName.startsWith("Windows")) {
      var appData = home.resolve("AppData");
      return new AppFolders(
          base(env, "APPDATA", appData.resolve("Roaming")).resolve("HooriAPI"),
          base(env, "LOCALAPPDATA", appData.resolve("Local")).resolve("HooriAPI"));
    }
    return new AppFolders(
        base(env, "XDG_CONFIG_HOME", home.resolve(".config")).resolve("hooriapi"),
        base(env, "XDG_DATA_HOME", home.resolve(".local").resolve("share")).resolve("hooriapi"));
  }

  // Relative paths in XDG or Windows environment variables are ignored so settings never follow
  // an arbitrary working directory.
  private static Path base(UnaryOperator<String> env, String variable, Path fallback) {
    var value = env.apply(variable);
    if (value == null || value.isEmpty()) {
      return fallback;
    }
    try {
      var path = Path.of(value);
      return path.isAbsolute() ? path : fallback;
    } catch (InvalidPathException _) {
      return fallback;
    }
  }
}
