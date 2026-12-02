package dev.hoori.api.core.service;

import dev.hoori.api.core.secret.Keyring;

/**
 * Facade exposing all HooriAPI application services and managing their shared resources. Closing
 * the registry releases underlying executors and HTTP clients cleanly.
 */
public interface ServiceRegistry extends AutoCloseable {

  /** Workspace persistence service. */
  WorkspaceService workspace();

  /** Environment persistence service. */
  EnvironmentService environments();

  /** Execution history service. */
  HistoryService history();

  /** Asynchronous HTTP execution service. */
  RequestExecutionService requests();

  /** OpenAPI 3.x / Swagger 2.0 specification importer. */
  OpenApiImportService openApi();

  /** Local domain-based cookie jar persistence service. */
  CookieJarService cookies();

  /** Persistent UI session state service (open tabs, active environment, preferences). */
  SessionService session();

  /**
   * Probes or returns the OS keyring used for secret environment variables. May block on initial
   * discovery (for example D-Bus on Linux) and must never be called on the UI thread.
   */
  Keyring keyring();

  @Override
  void close();
}
