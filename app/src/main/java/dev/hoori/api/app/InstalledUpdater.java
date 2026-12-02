package dev.hoori.api.app;

import com.rethinkj.updater.Asset;
import com.rethinkj.updater.Download;
import com.rethinkj.updater.Downloader;
import com.rethinkj.updater.GitHubSource;
import com.rethinkj.updater.Installation;
import com.rethinkj.updater.Release;
import java.io.IOException;
import java.net.URI;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** {@link Updater} implementation for a running {@code jpackage} app image. */
final class InstalledUpdater implements Updater {

  private final Installation installation;
  private final String apiOverride;
  private final Path downloads;
  private GitHubSource source;
  private Downloader downloader;

  InstalledUpdater(Installation installation, String apiOverride) {
    this.installation = installation;
    this.apiOverride = apiOverride;
    this.downloads = installation.updates().resolve("downloads");
  }

  @Override
  public Optional<Installation.Result> result() throws IOException {
    return installation.result();
  }

  @Override
  public void confirm() throws IOException {
    installation.confirm();
  }

  @Override
  public boolean writable() {
    return installation.writable();
  }

  @Override
  public List<Release> releases() throws IOException {
    return source().releases();
  }

  @Override
  public Download download(Release release, Asset asset) throws IOException {
    clearDownloads();
    return downloader().download(release, asset, Files.createDirectories(downloads), _ -> {});
  }

  @Override
  public void restart(Download download) throws IOException {
    installation.restart(download);
  }

  private synchronized GitHubSource source() {
    if (source == null) {
      source = apiOverride == null || apiOverride.isBlank()
          ? new GitHubSource(REPOSITORY)
          : new GitHubSource(URI.create(apiOverride), REPOSITORY, null);
    }
    return source;
  }

  private synchronized Downloader downloader() {
    if (downloader == null) {
      downloader = new Downloader();
    }
    return downloader;
  }

  private void clearDownloads() {
    try (var files = Files.newDirectoryStream(downloads)) {
      for (var file : files) {
        try {
          Files.deleteIfExists(file);
        } catch (IOException _) {
          // Best-effort cleanup of older archives.
        }
      }
    } catch (IOException | DirectoryIteratorException _) {
      // Directory may not exist yet.
    }
  }
}
