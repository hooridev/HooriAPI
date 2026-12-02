package dev.hoori.api.core.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Summary record of a previously executed HTTP request stored in the local history.
 *
 * @param id unique history entry identifier
 * @param timestamp when execution completed
 * @param method HTTP method that was sent
 * @param url request URL (without interpolated secret headers)
 * @param statusCode HTTP status code, or {@code 0} when the request failed before receiving one
 * @param duration elapsed round-trip duration
 * @param error failure message when {@code statusCode == 0}, or null on success
 */
public record HistoryEntry(
    UUID id,
    Instant timestamp,
    HttpMethod method,
    String url,
    int statusCode,
    Duration duration,
    String error) {

  public HistoryEntry {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(timestamp, "timestamp");
    Objects.requireNonNull(method, "method");
    Objects.requireNonNull(url, "url");
    Objects.requireNonNull(duration, "duration");
  }
}
