package dev.hoori.api.core.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Persisted UI session state restored across application restarts: open request tabs, active tab,
 * active environment, theme preference, cookie jar toggle, and update channel.
 */
public record SessionState(
    List<HttpRequestSpec> openRequests,
    int activeTabIndex,
    UUID activeEnvironmentId,
    boolean darkTheme,
    boolean cookiesEnabled,
    UpdateChannel updateChannel) {

  /** Default state used on first launch before a session file exists. */
  public static final SessionState DEFAULT =
      new SessionState(List.of(), -1, null, true, true, UpdateChannel.STABLE);

  public SessionState {
    openRequests = List.copyOf(Objects.requireNonNull(openRequests, "openRequests"));
    Objects.requireNonNull(updateChannel, "updateChannel");
  }
}
