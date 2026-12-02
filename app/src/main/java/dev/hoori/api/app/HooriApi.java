package dev.hoori.api.app;

import com.rethinkj.ui.App;
import com.rethinkj.ui.Colors;
import com.rethinkj.ui.Script;
import com.rethinkj.ui.kit.AppIcon;
import com.rethinkj.ui.kit.Symbol;
import com.rethinkj.ui.kit.Theme;
import com.rethinkj.ui.render.GpuPresenter;
import com.rethinkj.ui.text.TextRendering;
import com.rethinkj.ui.window.SystemDialogs;
import com.rethinkj.ui.window.Window;
import com.rethinkj.ui.window.WindowIcon;
import com.rethinkj.ui.window.WindowLoop;
import com.rethinkj.updater.Installation;
import dev.hoori.api.core.AppFolders;
import dev.hoori.api.core.DesktopEntry;
import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.service.ServiceRegistry;
import dev.hoori.api.services.LocalServices;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

/** Entry point, brand identity, and composition root of the HooriAPI desktop application. */
public final class HooriApi {

  static final String NAME = "HooriAPI";

  /** HooriAPI's brand accent used for its window icon and title bar badge. */
  static final int COLOR = Colors.rgb(0x4F46E5);

  /** Application icon rendered at any requested size. */
  static final WindowIcon ICON = WindowIcon.of(
      size -> Theme.CURRENT.with(Theme.DARK, () -> AppIcon.appIcon(size, COLOR, Symbol.GLOBE)));

  private HooriApi() {}

  /** Version reported by the JAR manifest, or {@code "Development build"} when run unpacked. */
  static String version() {
    String version = HooriApi.class.getPackage().getImplementationVersion();
    return version == null ? "Development build" : version;
  }

  /** Creates a runnable {@link App} wired to {@code services} for headless scripts and tests. */
  static App<AppState> app(ServiceRegistry services, String version) {
    return app(services, null, version);
  }

  /** Creates a runnable {@link App} with an optional injected {@link Updater}. */
  static App<AppState> app(ServiceRegistry services, Updater updater, String version) {
    var state = new AppState(services, updater, version);
    App<AppState> app = provide(new App<>(state, MainFrame::view));
    state.app = app;
    // Headless snaps use consistent Linux text rendering across platforms.
    app.textRendering(TextRendering.LINUX);
    state.start();
    return app;
  }

  static App<AppState> provide(App<AppState> app) {
    return app.provide(Theme.CURRENT, s -> s.theme);
  }

  /**
   * Launches the desktop window, or runs headless with {@code --script <file> --out <folder>}. A
   * script run always uses an isolated temporary folder (or {@code --config <folder>}) and never
   * touches the user's real configuration, OS keyring, or GitHub Releases.
   */
  public static void main(String[] args) throws IOException {
    var rest = new ArrayList<>(List.of(args));
    if (rest.contains("--script")) {
      Path folder = extractConfigFolder(rest);
      var folders = new AppFolders(folder.resolve("config"), folder.resolve("data"));
      Keyring none = new Keyring.Unavailable(Keyring.Reason.UNSUPPORTED_PLATFORM, "a script run");
      try (var services = LocalServices.create(folders, () -> none)) {
        Script.handle(rest.toArray(String[]::new), app(services, null, version()));
      }
      return;
    }

    GpuPresenter.prepare();
    var folders = AppFolders.find();
    Updater updater = Installation.launcher(folders.data().resolve("updates"))
        .map(inst -> Updater.of(inst, System.getProperty("hooriapi.releases")))
        .orElse(null);

    try (var services = LocalServices.create(folders)) {
      var state = new AppState(services, updater, version());
      App<AppState> app = provide(new App<>(state, MainFrame::view));
      state.app = app;
      app.textRendering(TextRendering.platform());
      state.start();

      String os = System.getProperty("os.name", "");
      String launcher = System.getProperty("jpackage.app-path");
      app.background(
          "write desktop entry", () -> DesktopEntry.write(os, launcher, folders), _ -> {}, _ -> {});

      SystemDialogs.reportFailure(NAME, () -> {
        Window.identity(DesktopEntry.ID, NAME);
        Window.Options options = Window.options().icon(ICON).frameless().minimumSize(640, 400);
        try (Window window = Window.open(NAME, 1200, 760, options);
            GpuPresenter presenter = new GpuPresenter(window)) {
          var loop = new WindowLoop(window, app, presenter);
          state.systemChanged(Window.systemAppearance());
          loop.appearance(state::systemChanged);
          var handle = loop.windows().of(app);
          handle.onShown(() -> state.updates.onFirstFrame(state));
          handle.onCloseRequest(state::onWindowCloseRequest);
          loop.run();
        }
      });
    }
  }

  private static Path extractConfigFolder(List<String> args) throws IOException {
    int at = args.indexOf("--config");
    if (at >= 0 && at + 1 < args.size()) {
      Path folder = Path.of(args.remove(at + 1));
      args.remove(at);
      return folder;
    }
    return Files.createTempDirectory("hooriapi-script-", ownerOnly());
  }

  private static FileAttribute<?>[] ownerOnly() {
    if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
      return new FileAttribute<?>[0];
    }
    return new FileAttribute<?>[] {
      PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
    };
  }
}
