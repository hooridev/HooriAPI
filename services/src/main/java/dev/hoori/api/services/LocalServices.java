package dev.hoori.api.services;

import dev.hoori.api.core.AppFolders;
import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.service.CookieJarService;
import dev.hoori.api.core.service.EnvironmentService;
import dev.hoori.api.core.service.HistoryService;
import dev.hoori.api.core.service.OpenApiImportService;
import dev.hoori.api.core.service.RequestExecutionService;
import dev.hoori.api.core.service.ServiceRegistry;
import dev.hoori.api.core.service.SessionService;
import dev.hoori.api.core.service.WorkspaceService;
import dev.hoori.api.services.http.JdkRequestExecutionService;
import dev.hoori.api.services.openapi.JacksonOpenApiImportService;
import dev.hoori.api.services.secret.PlatformKeyring;
import dev.hoori.api.services.storage.FileCookieJarService;
import dev.hoori.api.services.storage.FileEnvironmentService;
import dev.hoori.api.services.storage.FileHistoryService;
import dev.hoori.api.services.storage.FileSessionService;
import dev.hoori.api.services.storage.FileWorkspaceService;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Default {@link ServiceRegistry} wiring HooriAPI's local file stores, platform OS keyring,
 * OpenAPI importer, cookie jar, session persistence, and JDK HTTP client via explicit constructor
 * injection (no reflection).
 */
public final class LocalServices implements ServiceRegistry {

  private final WorkspaceService workspace;
  private final EnvironmentService environments;
  private final HistoryService history;
  private final JdkRequestExecutionService requests;
  private final OpenApiImportService openApi;
  private final CookieJarService cookies;
  private final SessionService session;
  private final Supplier<Keyring> keyringFactory;
  private final Object keyringLock = new Object();
  private volatile Keyring cachedKeyring;

  private LocalServices(
      WorkspaceService workspace,
      EnvironmentService environments,
      HistoryService history,
      JdkRequestExecutionService requests,
      OpenApiImportService openApi,
      CookieJarService cookies,
      SessionService session,
      Supplier<Keyring> keyringFactory) {
    this.workspace = workspace;
    this.environments = environments;
    this.history = history;
    this.requests = requests;
    this.openApi = openApi;
    this.cookies = cookies;
    this.session = session;
    this.keyringFactory = keyringFactory;
  }

  /** Creates a local service registry using the platform OS keyring for secret variables. */
  public static LocalServices create(AppFolders folders) {
    return create(folders, PlatformKeyring::find);
  }

  /**
   * Creates a local service registry with a custom keyring provider (for example {@link
   * Keyring.Unavailable} in headless script runs).
   */
  public static LocalServices create(AppFolders folders, Supplier<Keyring> keyringFactory) {
    Objects.requireNonNull(folders, "folders");
    Objects.requireNonNull(keyringFactory, "keyringFactory");
    var holder = new LocalServices[1];
    Supplier<Keyring> lazyKeyring = () -> holder[0].keyring();
    var registry = new LocalServices(
        new FileWorkspaceService(folders.config()),
        new FileEnvironmentService(folders.config(), lazyKeyring),
        new FileHistoryService(folders.data()),
        new JdkRequestExecutionService(),
        new JacksonOpenApiImportService(),
        new FileCookieJarService(folders.data()),
        new FileSessionService(folders.config()),
        keyringFactory);
    holder[0] = registry;
    return registry;
  }

  @Override
  public WorkspaceService workspace() {
    return workspace;
  }

  @Override
  public EnvironmentService environments() {
    return environments;
  }

  @Override
  public HistoryService history() {
    return history;
  }

  @Override
  public RequestExecutionService requests() {
    return requests;
  }

  @Override
  public OpenApiImportService openApi() {
    return openApi;
  }

  @Override
  public CookieJarService cookies() {
    return cookies;
  }

  @Override
  public SessionService session() {
    return session;
  }

  @Override
  public Keyring keyring() {
    Keyring result = cachedKeyring;
    if (result != null) {
      return result;
    }
    synchronized (keyringLock) {
      result = cachedKeyring;
      if (result == null) {
        result = Objects.requireNonNull(keyringFactory.get(), "keyring");
        cachedKeyring = result;
      }
      return result;
    }
  }

  @Override
  public void close() {
    requests.close();
  }
}
