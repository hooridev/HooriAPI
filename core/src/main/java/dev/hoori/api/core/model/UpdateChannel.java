package dev.hoori.api.core.model;

/** Release channel used by the built-in updater. */
public enum UpdateChannel {
  STABLE(null),
  NIGHTLY("nightly");

  private final String preReleaseId;

  UpdateChannel(String preReleaseId) {
    this.preReleaseId = preReleaseId;
  }

  /** Pre-release identifier passed to rethinkj Updater, or null for stable releases only. */
  public String preReleaseId() {
    return preReleaseId;
  }
}
