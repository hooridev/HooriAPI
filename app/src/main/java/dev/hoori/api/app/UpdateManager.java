package dev.hoori.api.app;

import static com.rethinkj.ui.kit.Button.button;

import com.rethinkj.ui.El;
import com.rethinkj.ui.kit.Button;
import com.rethinkj.ui.kit.Callout;
import com.rethinkj.updater.Asset;
import com.rethinkj.updater.Download;
import com.rethinkj.updater.Release;
import com.rethinkj.updater.Update;
import com.rethinkj.updater.Version;
import dev.hoori.api.core.model.UpdateChannel;
import java.util.Optional;

/** Manages startup confirmation, update checks, channel selection, download, and restart. */
final class UpdateManager {

  private record Offer(Release release, Asset asset, boolean writable) {}

  final Updater updater;
  private final Version installed;

  UpdateChannel channel;
  boolean checking;
  boolean downloading;
  private Offer offered;
  private Download ready;
  private String notice;
  private Callout.Kind noticeKind = Callout.Kind.INFO;
  private boolean dismissed;

  UpdateManager(Updater updater, String version) {
    this.updater = updater;
    this.installed = parseVersion(version);
    this.channel = installed != null
            && installed.isPreRelease()
            && "nightly".equals(installed.preRelease().getFirst())
        ? UpdateChannel.NIGHTLY
        : UpdateChannel.STABLE;
  }

  boolean supported() {
    return updater != null && installed != null;
  }

  /** Confirms the first rendered frame so the helper does not roll back, then checks for updates. */
  void onFirstFrame(AppState state) {
    if (!supported()) {
      return;
    }
    state.app.background(
        "confirm update",
        () -> {
          updater.confirm();
          return updater.result();
        },
        result -> {
          if (result.isPresent() && result.get().status() != null) {
            state.message = "Previous update status: " + result.get().status();
          }
          checkNow(state, false);
        },
        _ -> checkNow(state, false));
  }

  void setChannel(AppState state, UpdateChannel next) {
    if (channel == next) {
      return;
    }
    channel = next;
    offered = null;
    ready = null;
    dismissed = false;
    state.saveSession();
    if (supported()) {
      checkNow(state, true);
    } else {
      state.message =
          "Update channel set to " + (next == UpdateChannel.NIGHTLY ? "Nightly" : "Stable");
    }
  }

  void checkNow(AppState state, boolean interactive) {
    if (!supported()) {
      if (interactive) {
        state.message = "Updates are available only in installed app bundles.";
      }
      return;
    }
    if (checking || downloading) {
      return;
    }
    checking = true;
    UpdateChannel activeChannel = channel;
    state.app.background(
        "check for updates",
        () -> {
          var releases = updater.releases();
          Optional<Update> found = Update.find(installed, releases, activeChannel.preReleaseId());
          if (found.isEmpty()) {
            return Optional.<Offer>empty();
          }
          Release release = found.get().latest();
          Optional<Asset> asset = release.asset(Updater.ASSET);
          return asset.map(a -> new Offer(release, a, updater.writable()));
        },
        found -> {
          checking = false;
          if (found.isEmpty()) {
            offered = null;
            if (interactive) {
              state.message = "HooriAPI is up to date.";
            }
            return;
          }
          offered = found.get();
          dismissed = false;
          noticeKind = Callout.Kind.INFO;
          notice = "HooriAPI " + offered.release().version() + " is available.";
        },
        failure -> {
          checking = false;
          if (interactive) {
            state.message = "Update check failed: "
                + (failure.getMessage() == null ? "network error" : failure.getMessage());
          }
        });
  }

  void download(AppState state) {
    if (!supported() || offered == null || downloading) {
      return;
    }
    Offer target = offered;
    downloading = true;
    notice = "Downloading HooriAPI " + target.release().version() + "...";
    state.app.background(
        "download update",
        () -> updater.download(target.release(), target.asset()),
        downloaded -> {
          downloading = false;
          ready = downloaded;
          noticeKind = Callout.Kind.SUCCESS;
          notice = "HooriAPI " + target.release().version() + " is ready to install.";
        },
        failure -> {
          downloading = false;
          noticeKind = Callout.Kind.DANGER;
          notice = "Download failed: "
              + (failure.getMessage() == null ? "unknown error" : failure.getMessage());
        });
  }

  void restartToApply(AppState state) {
    if (!supported() || ready == null) {
      return;
    }
    Download toApply = ready;
    state.saveSessionSync();
    state.app.background(
        "restart for update",
        () -> {
          updater.restart(toApply);
          return null;
        },
        _ -> {
          var handle = state.app.windows().of(state.app);
          if (handle != null) {
            handle.close();
          }
        },
        failure -> {
          noticeKind = Callout.Kind.DANGER;
          notice = "Could not restart for update: "
              + (failure.getMessage() == null ? "unknown error" : failure.getMessage());
        });
  }

  El banner(AppState state) {
    if (dismissed || notice == null) {
      return null;
    }
    El dismissBtn = button(Button.Variant.GHOST, "Dismiss", () -> dismissed = true);
    if (ready != null) {
      return Callout.callout(
          noticeKind,
          "Update ready",
          notice,
          button(Button.Variant.PRIMARY, "Restart now", () -> restartToApply(state))
              .key("update-restart"),
          dismissBtn);
    }
    if (offered != null && offered.writable() && !downloading) {
      return Callout.callout(
          noticeKind,
          "Update available",
          notice,
          button(Button.Variant.PRIMARY, "Download", () -> download(state)).key("update-download"),
          dismissBtn);
    }
    return Callout.callout(noticeKind, "Updates", notice, dismissBtn);
  }

  private static Version parseVersion(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      return Version.parse(raw);
    } catch (IllegalArgumentException _) {
      return null;
    }
  }
}
