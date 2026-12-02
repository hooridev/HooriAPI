package dev.hoori.api.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rethinkj.ui.App;
import com.rethinkj.ui.Script;
import com.rethinkj.ui.kit.Tree;
import com.rethinkj.updater.Asset;
import com.rethinkj.updater.Download;
import com.rethinkj.updater.Installation;
import com.rethinkj.updater.Release;
import com.rethinkj.updater.Version;
import dev.hoori.api.core.model.CookieJar;
import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.HistoryEntry;
import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.HttpResponseData;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.SessionState;
import dev.hoori.api.core.model.UpdateChannel;
import dev.hoori.api.core.model.Workspace;
import dev.hoori.api.core.model.WorkspaceEntry;
import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.secret.SecretStore;
import dev.hoori.api.core.service.CookieJarService;
import dev.hoori.api.core.service.EnvironmentService;
import dev.hoori.api.core.service.HistoryService;
import dev.hoori.api.core.service.OpenApiImportService;
import dev.hoori.api.core.service.RequestExecutionService;
import dev.hoori.api.core.service.ServiceRegistry;
import dev.hoori.api.core.service.SessionService;
import dev.hoori.api.core.service.WorkspaceService;
import dev.hoori.api.services.openapi.JacksonOpenApiImportService;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HooriApiTest {

  private static final class InMemoryServices implements ServiceRegistry {
    Workspace workspace = Workspace.EMPTY;
    List<Environment> environments = List.of();
    final List<HistoryEntry> history = new ArrayList<>();
    CookieJar cookieJar = CookieJar.EMPTY;
    SessionState session = SessionState.DEFAULT;
    final Map<UUID, String> secrets = new HashMap<>();
    HttpRequestSpec lastExecuted;

    private final SecretStore secretStore = new SecretStore() {
      @Override
      public void store(UUID key, char[] secret) {
        secrets.put(key, new String(secret));
      }

      @Override
      public Optional<char[]> read(UUID key) {
        String value = secrets.get(key);
        return value == null ? Optional.empty() : Optional.of(value.toCharArray());
      }

      @Override
      public void delete(UUID key) {
        secrets.remove(key);
      }
    };

    @Override
    public WorkspaceService workspace() {
      return new WorkspaceService() {
        @Override
        public Workspace load() {
          return workspace;
        }

        @Override
        public void save(Workspace next) {
          workspace = next;
        }
      };
    }

    @Override
    public EnvironmentService environments() {
      return new EnvironmentService() {
        @Override
        public List<Environment> load() {
          return environments;
        }

        @Override
        public void save(List<Environment> next) {
          environments = List.copyOf(next);
        }
      };
    }

    @Override
    public HistoryService history() {
      return new HistoryService() {
        @Override
        public List<HistoryEntry> load() {
          return List.copyOf(history);
        }

        @Override
        public void append(HistoryEntry entry) {
          history.addFirst(entry);
        }

        @Override
        public void clear() {
          history.clear();
        }
      };
    }

    @Override
    public RequestExecutionService requests() {
      return (request, _) -> {
        lastExecuted = request;
        return CompletableFuture.completedFuture(new HttpResponseData(
            200,
            List.of(
                KeyValue.of("Content-Type", "application/json"),
                KeyValue.of("X-Request-Id", "req-42"),
                KeyValue.of("Set-Cookie", "session=tok123; Path=/; HttpOnly; Secure")),
            "{\"ok\":true}".getBytes(StandardCharsets.UTF_8),
            Duration.ofMillis(12),
            request.url()));
      };
    }

    @Override
    public OpenApiImportService openApi() {
      return new JacksonOpenApiImportService();
    }

    @Override
    public CookieJarService cookies() {
      return new CookieJarService() {
        @Override
        public CookieJar load() {
          return cookieJar;
        }

        @Override
        public void save(CookieJar next) {
          cookieJar = next;
        }

        @Override
        public void clear() {
          cookieJar = CookieJar.EMPTY;
        }
      };
    }

    @Override
    public SessionService session() {
      return new SessionService() {
        @Override
        public SessionState load() {
          return session;
        }

        @Override
        public void save(SessionState next) {
          session = next;
        }
      };
    }

    @Override
    public Keyring keyring() {
      return new Keyring.Available(secretStore);
    }

    @Override
    public void close() {
      // Nothing to close in memory fake.
    }
  }

  @Test
  void emptyAppRendersWorkspaceShellAndAboutDialog(@TempDir Path out) throws IOException {
    try (var services = new InMemoryServices()) {
      App<AppState> app = HooriApi.app(services, "Development build");
      Script.run("""
          size 1200 760
          frame
          await
          frame
          snap start
          press #version
          frame
          advance 1
          frame
          snap about
          """, app, out);

      String start = Files.readString(out.resolve("start.tree.txt"));
      assertTrue(start.contains("#main-menu"), start);
      assertTrue(start.contains("#env-switcher"), start);
      assertTrue(start.contains("#sidebar"), start);
      assertTrue(start.contains("#tabs"), start);
      assertTrue(start.contains("role=status label=\"No collections yet\""), start);
      assertTrue(start.contains("role=status label=\"No tabs open\""), start);
      assertTrue(start.contains("role=status label=\"Status bar\""), start);
      assertTrue(Files.size(out.resolve("start.png")) > 0);

      String about = Files.readString(out.resolve("about.tree.txt"));
      assertTrue(about.contains("role=dialog label=\"About HooriAPI\""), about);
    }
  }

  @Test
  void requestEditorSupportsParamsAuthSendingAndResponseTabs(@TempDir Path out) throws IOException {
    try (var services = new InMemoryServices()) {
      App<AppState> app = HooriApi.app(services, "0.1.0-test");
      Script.run("""
          size 1200 760
          frame
          await
          frame
          press #welcome-new-request
          frame
          press #url
          type "https://api.example.com/health"
          frame
          press #param-add
          frame
          press #param-name-0
          type "verbose"
          frame
          press #param-value-0
          type "true"
          frame
          press role=radio label="Auth"
          frame
          press #auth-type
          frame
          advance 1
          frame
          press role=menuitem label="Bearer Token"
          frame
          press #auth-bearer-token
          type "my-bearer-token"
          frame
          press #send
          await
          frame
          await
          frame
          snap body
          press role=radio label="Headers (3)"
          frame
          snap headers
          press role=radio label="Cookies (1)"
          frame
          snap cookies
          """, app, out);

      assertEquals("https://api.example.com/health", services.lastExecuted.url());
      assertEquals(List.of(KeyValue.of("verbose", "true")), services.lastExecuted.queryParams());
      assertEquals(new RequestAuth.Bearer("my-bearer-token"), services.lastExecuted.auth());
      assertEquals(1, services.history.size());

      String body = Files.readString(out.resolve("body.tree.txt"));
      assertTrue(body.contains("label=\"200\""), body);
      assertTrue(body.contains("#response-body"), body);

      String headers = Files.readString(out.resolve("headers.tree.txt"));
      assertTrue(headers.contains("X-Request-Id"), headers);

      String cookies = Files.readString(out.resolve("cookies.tree.txt"));
      assertTrue(cookies.contains("session"), cookies);
      assertTrue(cookies.contains("HttpOnly, Secure"), cookies);
    }
  }

  @Test
  void collectionsCreateFolderSaveAndRenameRequest(@TempDir Path out) throws IOException {
    try (var services = new InMemoryServices()) {
      App<AppState> app = HooriApi.app(services, "0.1.0-test");
      Script.run("""
          size 1200 760
          frame
          await
          frame
          press #sidebar-new-folder
          frame
          advance 1
          frame
          type "Users API"
          frame
          press #name-dialog-confirm
          await
          frame
          press #welcome-new-request
          frame
          press #url
          type "https://api.example.com/users"
          frame
          press #save-request
          frame
          advance 1
          frame
          press #name-dialog-confirm
          await
          frame
          snap collections
          """, app, out);

      assertEquals(2, services.workspace.entries().size());
      assertEquals(1, services.workspace.allRequests().size());
      assertEquals(
          "https://api.example.com/users",
          services.workspace.allRequests().getFirst().name());
      String tree = Files.readString(out.resolve("collections.tree.txt"));
      assertTrue(tree.contains("Users API"), tree);
      assertTrue(tree.contains("#collections-tree"), tree);
    }
  }

  @Test
  void environmentEditorCreatesSecretVariableAndUpdatesTitleBarSwitcher(@TempDir Path out)
      throws IOException {
    try (var services = new InMemoryServices()) {
      App<AppState> app = HooriApi.app(services, "0.1.0-test");
      Script.run("""
          size 1200 760
          frame
          await
          frame
          press #welcome-new-environment
          frame
          advance 1
          frame
          type "Staging"
          frame
          press #name-dialog-confirm
          await
          frame
          press #env-var-add-secret
          frame
          press #env-var-name-0
          type "apiToken"
          frame
          press #env-var-value-0
          type "super-secret-value"
          frame
          press #save-environment
          await
          frame
          snap env
          """, app, out);

      assertEquals(1, services.environments.size());
      var savedEnv = services.environments.getFirst();
      assertEquals("Staging", savedEnv.name());
      assertEquals(1, savedEnv.variables().size());
      assertTrue(savedEnv.variables().getFirst().secret());
      assertEquals("apiToken", savedEnv.variables().getFirst().name());
      assertEquals("super-secret-value", savedEnv.variables().getFirst().value());

      // Masked secret must not leak into the accessibility / element tree dump.
      String envTree = Files.readString(out.resolve("env.tree.txt"));
      assertTrue(envTree.contains("label=\"Staging\""), envTree);
      assertInstanceOf(Keyring.Available.class, app.state().keyring);
      assertTrue(!envTree.contains("super-secret-value"), envTree);
    }
  }

  @Test
  void curlImportExportOpenApiImportAndTreeMoveWorkEndToEnd(@TempDir Path out) throws IOException {
    try (var services = new InMemoryServices()) {
      App<AppState> app = HooriApi.app(services, "0.1.0-test");
      Script.run("""
          size 1200 760
          frame
          await
          frame
          press #welcome-import-curl
          frame
          advance 1
          frame
          type "curl -X POST https://api.example.com/orders -H 'Authorization: Bearer tok99'"
          frame
          press #import-confirm
          frame
          press #copy-curl
          frame
          press #sidebar-import-openapi
          frame
          advance 1
          frame
          press #import-input
          frame
          type "{openapi: '3.0.3', info: {title: 'Demo API'}, paths: {'/ping': {get: {summary: 'Ping'}}}}"
          frame
          press #import-confirm
          await
          frame
          await
          frame
          """, app, out);

      // cURL imported into RequestTab and copied back to clipboard.
      var activeTab =
          assertInstanceOf(RequestTab.class, app.state().tabs.main().active().activeTab());
      assertEquals(HttpMethod.POST, activeTab.spec.method());
      assertEquals("https://api.example.com/orders", activeTab.spec.url());
      assertEquals(new RequestAuth.Bearer("tok99"), activeTab.spec.auth());
      String copied = app.clipboard().read();
      assertTrue(copied.contains("curl") && copied.contains("Bearer tok99"), copied);

      // OpenAPI YAML imported as a folder in workspace.
      assertEquals(1, services.workspace.entries().size());
      var importedFolder = assertInstanceOf(
          WorkspaceEntry.Folder.class, services.workspace.entries().getFirst());
      assertEquals("Demo API", importedFolder.name());
      assertEquals(1, services.workspace.allRequests().size());

      // Tree drag-and-drop move handler updates workspace and persists.
      var extraReq =
          HttpRequestSpec.untitled().withName("Extra").withUrl("https://api.example.com/x");
      app.state().workspace = app.state().workspace.withSavedRequest(null, extraReq);
      var movedNode = app.state().workspace.findEntry(extraReq.id()).orElseThrow();
      var move = new Tree.Move<>(movedNode, importedFolder, Tree.Place.INTO);
      assertTrue(app.state().canMoveEntry(move));
      app.state().moveEntry(move);
      assertEquals(1, app.state().workspace.entries().size());
      var updatedFolder = (WorkspaceEntry.Folder)
          app.state().workspace.findEntry(importedFolder.id()).orElseThrow();
      assertEquals(2, updatedFolder.entries().size());
    }
  }

  @Test
  void commandPaletteUrlQuerySyncAndDuplicateWorkEndToEnd(@TempDir Path out) throws IOException {
    try (var services = new InMemoryServices()) {
      var savedReq = HttpRequestSpec.untitled()
          .withName("List Users")
          .withUrl("https://api.example.com/users");
      var prodEnv = new Environment(UUID.randomUUID(), "Production", List.of());
      services.workspace = Workspace.EMPTY.withSavedRequest(null, savedReq);
      services.environments = List.of(prodEnv);

      App<AppState> app = HooriApi.app(services, "0.1.0-test");
      Script.run("""
          size 1200 760
          frame
          await
          frame
          press #titlebar-search
          frame
          advance 1
          frame
          type "@List Users"
          frame
          key Enter
          frame
          press #url
          type "?page=2"
          frame
          press #param-value-0
          type "0"
          frame
          key D control
          await
          frame
          key P control
          frame
          advance 1
          frame
          type "Production"
          frame
          key Enter
          frame
          """, app, out);

      // Command Palette opened List Users, URL->Params->URL synced cleanly without duplicating
      // query.
      assertEquals(2, services.workspace.allRequests().size());
      assertEquals("List Users (copy)", services.workspace.allRequests().get(1).name());

      var activeTab =
          assertInstanceOf(RequestTab.class, app.state().tabs.main().active().activeTab());
      assertEquals("List Users (copy)", activeTab.spec.name());
      assertEquals("https://api.example.com/users", activeTab.spec.url());
      assertEquals(List.of(KeyValue.of("page", "20")), activeTab.spec.queryParams());
      assertEquals("https://api.example.com/users?page=20", activeTab.urlInput);

      // Command Palette switched active environment to Production.
      assertEquals("Production", app.state().activeEnvironment.name());
    }
  }

  @Test
  void sessionRestoreCookieJarFollowUpAndUpdaterBannerWork(@TempDir Path out) throws IOException {
    try (var services = new InMemoryServices()) {
      var env = new Environment(UUID.randomUUID(), "Local", List.of());
      var restoredReq = HttpRequestSpec.untitled()
          .withName("Session Endpoint")
          .withUrl("https://api.example.com/session");
      services.environments = List.of(env);
      services.session =
          new SessionState(List.of(restoredReq), 0, env.id(), true, true, UpdateChannel.STABLE);

      String assetName = File.separatorChar == '\\'
          ? "HooriAPI-0.2.0-windows-x64.zip"
          : "HooriAPI-0.2.0-linux-x64.tar.gz";
      var newerRelease = new Release(
          Version.parse("0.2.0"),
          "v0.2.0",
          "HooriAPI 0.2.0",
          Instant.parse("2026-12-03T00:00:00Z"),
          "",
          false,
          URI.create("https://github.com/hooridev/HooriAPI/releases/tag/v0.2.0"),
          List.of(new Asset(
              assetName, URI.create("https://example.com/" + assetName), 1024L, "0".repeat(64))));

      Updater fakeUpdater = new Updater() {
        @Override
        public Optional<Installation.Result> result() {
          return Optional.empty();
        }

        @Override
        public void confirm() {
          // No-op in test.
        }

        @Override
        public boolean writable() {
          return true;
        }

        @Override
        public List<Release> releases() {
          return List.of(newerRelease);
        }

        @Override
        public Download download(Release release, Asset asset) {
          throw new UnsupportedOperationException();
        }

        @Override
        public void restart(Download download) {
          throw new UnsupportedOperationException();
        }
      };

      App<AppState> app = HooriApi.app(services, fakeUpdater, "0.1.0");
      Script.run("""
          size 1200 760
          frame
          await
          frame
          press #send
          await
          frame
          await
          frame
          press #send
          await
          frame
          await
          frame
          """, app, out);

      // Session restored the open request tab and active environment.
      assertEquals("Local", app.state().activeEnvironment.name());
      assertEquals(1, app.state().tabs.main().active().tabs().size());

      // First response stored Set-Cookie; second request automatically attached Cookie header.
      assertEquals(1, services.cookieJar.cookies().size());
      assertTrue(
          services.lastExecuted.headers().stream()
              .anyMatch(h -> h.name().equals("Cookie") && h.value().equals("session=tok123")),
          services.lastExecuted.headers().toString());

      // Trigger updater check and verify offer banner renders.
      app.state().updates.checkNow(app.state(), true);
      Script.run("""
          await
          frame
          snap update
          """, app, out);
      String updateTree = Files.readString(out.resolve("update.tree.txt"));
      assertTrue(updateTree.contains("HooriAPI 0.2.0 is available."), updateTree);
      assertTrue(updateTree.contains("#update-download"), updateTree);
    }
  }
}
