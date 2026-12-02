package dev.hoori.api.app;

import com.rethinkj.ui.render.Png;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Writes {@code HooriAPI.png} and {@code HooriAPI.ico} during the {@code bundle} build profile. */
final class BundleIcon {

  private BundleIcon() {}

  public static void main(String[] args) throws IOException {
    var folder = Files.createDirectories(Path.of(args[0]));
    Files.write(folder.resolve(HooriApi.NAME + ".png"), Png.encode(HooriApi.ICON.image(256)));
    Files.write(folder.resolve(HooriApi.NAME + ".ico"), HooriApi.ICON.ico());
  }
}
