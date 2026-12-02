package dev.hoori.api.app;

import com.rethinkj.updater.Asset;
import com.rethinkj.updater.Download;
import com.rethinkj.updater.Installation;
import com.rethinkj.updater.Release;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Updates an installed HooriAPI app image from GitHub Releases using rethinkj Updater. Every call
 * blocks on disk or network and must never run on the UI thread.
 */
interface Updater {

  String REPOSITORY = "hooridev/HooriAPI";

  /** Release archive filename pattern for the current platform. */
  Pattern ASSET = Pattern.compile(
      File.separatorChar == '\\'
          ? "HooriAPI-.*-windows-x64\\.zip"
          : "HooriAPI-.*-linux-x64\\.tar\\.gz");

  /** Outcome reported by the updater helper after the previous restart, if any. */
  Optional<Installation.Result> result() throws IOException;

  /** Confirms to a waiting updater helper that this version displayed its first frame cleanly. */
  void confirm() throws IOException;

  /** Whether the current user can write to the app installation folder. */
  boolean writable();

  /** Lists published GitHub releases. */
  List<Release> releases() throws IOException;

  /** Downloads and verifies the selected release archive. */
  Download download(Release release, Asset asset) throws IOException;

  /** Launches the updater helper to replace the app image on exit and restart. */
  void restart(Download download) throws IOException;

  /** Creates an updater backed by an installed {@code jpackage} app image. */
  static Updater of(Installation installation, String apiOverride) {
    return new InstalledUpdater(installation, apiOverride);
  }
}
