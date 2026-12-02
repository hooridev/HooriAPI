package dev.hoori.api.app;

import com.rethinkj.ui.App;
import com.rethinkj.ui.kit.CommandPalette;
import com.rethinkj.ui.kit.Menu;
import com.rethinkj.ui.kit.Rail;
import com.rethinkj.ui.kit.Split;
import com.rethinkj.ui.kit.TabGroups;
import com.rethinkj.ui.kit.Theme;
import com.rethinkj.ui.kit.Tree;
import com.rethinkj.ui.window.SystemAppearance;
import com.rethinkj.ui.window.Window;
import com.rethinkj.ui.window.Windows;
import dev.hoori.api.core.curl.CurlCodec;
import dev.hoori.api.core.model.CookieJar;
import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.HistoryEntry;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.ResponseCookie;
import dev.hoori.api.core.model.SessionState;
import dev.hoori.api.core.model.Workspace;
import dev.hoori.api.core.model.WorkspaceEntry;
import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.service.ServiceException;
import dev.hoori.api.core.service.ServiceRegistry;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Mutable UI state mutated exclusively on the UI thread; all I/O runs via {@link App#background}. */
final class AppState {

  static final int PANEL_COLLECTIONS = 0;
  static final int PANEL_ENVIRONMENTS = 1;
  static final int PANEL_HISTORY = 2;
  static final Split.Position DEFAULT_SIDEBAR = Split.Position.first(270);

  private record InitialLoad(
      Workspace workspace,
      List<Environment> environments,
      List<HistoryEntry> history,
      CookieJar cookieJar,
      SessionState session,
      Keyring keyring) {}

  App<AppState> app;
  final ServiceRegistry services;
  final UpdateManager updates;
  final String version;

  Theme theme = Theme.DARK;
  boolean themeCustomized;
  Split.Position sidebar = DEFAULT_SIDEBAR;
  final Menu.State mainMenu = new Menu.State();
  final Menu.State envSwitcherMenu = new Menu.State();
  final Menu.State treeContextMenu = new Menu.State();
  final Tree.Dragging treeDragging = new Tree.Dragging();
  final CommandPalette.State palette = new CommandPalette.State();
  final Rail.State rail = new Rail.State();
  int panel = PANEL_COLLECTIONS;
  final TabGroups<AppTab> tabs = new TabGroups<AppTab>(List.of(), this::openDetachedWindow)
      .hideEmptyBar(true)
      .onClosed(this::handleTabClosed);

  Workspace workspace = Workspace.EMPTY;
  WorkspaceEntry selectedEntry;
  List<Environment> environments = List.of();
  Environment activeEnvironment = Environment.EMPTY;
  List<HistoryEntry> history = List.of();
  CookieJar cookieJar = CookieJar.EMPTY;
  boolean cookiesEnabled = true;
  Keyring keyring =
      new Keyring.Unavailable(Keyring.Reason.NO_SERVICE, "Keyring has not been initialized yet");

  boolean loaded;
  String loadError;
  String message;
  boolean aboutOpen;
  NameDialog nameDialog;
  ImportDialog importDialog;

  AppState(ServiceRegistry services, Updater updater, String version) {
    this.services = Objects.requireNonNull(services, "services");
    this.version = Objects.requireNonNull(version, "version");
    this.updates = new UpdateManager(updater, version);
  }

  /** Loads workspace, environments, history, cookies, session, and OS keyring off the UI thread. */
  void start() {
    app.background(
        "load workspace",
        () -> {
          Keyring discovered = services.keyring();
          return new InitialLoad(
              services.workspace().load(),
              services.environments().load(),
              services.history().load(),
              services.cookies().load(),
              services.session().load(),
              discovered);
        },
        data -> {
          workspace = data.workspace();
          environments = data.environments();
          history = data.history();
          cookieJar = data.cookieJar();
          keyring = data.keyring();
          restoreSession(data.session());
          loaded = true;
          loadError = null;
        },
        failure -> {
          loaded = true;
          loadError =
              failure.getMessage() != null ? failure.getMessage() : "Could not load workspace.";
        });
  }

  private void restoreSession(SessionState session) {
    if (session == null) {
      return;
    }
    theme = session.darkTheme() ? Theme.DARK : Theme.LIGHT;
    themeCustomized = true;
    cookiesEnabled = session.cookiesEnabled();
    updates.channel = session.updateChannel();

    if (session.activeEnvironmentId() != null) {
      for (var env : environments) {
        if (env.id().equals(session.activeEnvironmentId())) {
          activeEnvironment = env;
          break;
        }
      }
    }

    var group = tabs.main().active();
    if (group.tabs().isEmpty() && !session.openRequests().isEmpty()) {
      for (var spec : session.openRequests()) {
        boolean persisted = workspace.findRequest(spec.id()).isPresent();
        tabs.add(group, group.tabs().size(), new RequestTab(spec, persisted));
      }
      int idx = session.activeTabIndex();
      if (idx >= 0 && idx < group.tabs().size()) {
        tabs.select(group, idx);
      }
    }
  }

  SessionState captureSession() {
    var openRequests = new ArrayList<HttpRequestSpec>();
    var group = tabs.main().active();
    int activeIndex = -1;
    var activeTab = group.activeTab();
    for (var tab : group.tabs()) {
      if (tab instanceof RequestTab rt) {
        if (tab == activeTab) {
          activeIndex = openRequests.size();
        }
        openRequests.add(rt.spec);
      }
    }
    UUID activeEnvId = activeEnvironment.equals(Environment.EMPTY) ? null : activeEnvironment.id();
    return new SessionState(
        openRequests,
        activeIndex,
        activeEnvId,
        theme == Theme.DARK,
        cookiesEnabled,
        updates.channel);
  }

  void saveSession() {
    if (!loaded || app == null) {
      return;
    }
    SessionState snapshot = captureSession();
    app.background(
        "save session",
        () -> {
          services.session().save(snapshot);
          return null;
        },
        _ -> {},
        _ -> {});
  }

  void saveSessionSync() {
    if (!loaded) {
      return;
    }
    try {
      services.session().save(captureSession());
    } catch (ServiceException _) {
      // Best-effort flush on exit or update restart.
    }
  }

  void onWindowCloseRequest() {
    saveSessionSync();
    var handle = app == null ? null : app.windows().of(app);
    if (handle != null) {
      handle.close();
    }
  }

  void newRequest() {
    openTab(new RequestTab(HttpRequestSpec.untitled(), false));
  }

  void openRequest(HttpRequestSpec spec) {
    for (var frame : tabs.frames()) {
      for (var group : frame.groups()) {
        var groupTabs = group.tabs();
        for (int i = 0; i < groupTabs.size(); i++) {
          if (groupTabs.get(i) instanceof RequestTab rt && rt.spec.id().equals(spec.id())) {
            tabs.select(group, i);
            saveSession();
            return;
          }
        }
      }
    }
    openTab(new RequestTab(spec, true));
  }

  void openHistoryEntry(HistoryEntry entry) {
    var spec = HttpRequestSpec.untitled()
        .withMethod(entry.method())
        .withUrl(entry.url())
        .withName(entry.url().isBlank() ? "Request" : entry.url());
    openTab(new RequestTab(spec, false));
  }

  void saveActiveTab() {
    AppTab active = tabs.main().active().activeTab();
    if (active instanceof RequestTab rt) {
      saveRequestTab(rt);
    } else if (active instanceof EnvironmentTab et) {
      saveEnvironmentTab(et);
    }
  }

  void saveRequestTab(RequestTab tab) {
    if (workspace.findRequest(tab.spec.id()).isEmpty() && "New Request".equals(tab.spec.name())) {
      nameDialog = new NameDialog(
          "Save Request",
          "Request name",
          defaultRequestName(tab.spec),
          "Save",
          name -> persistRequest(tab, tab.spec.withName(name)));
      return;
    }
    persistRequest(tab, tab.spec);
  }

  private void persistRequest(RequestTab tab, HttpRequestSpec toSave) {
    UUID parentFolderId = selectedFolderId();
    Workspace updated = workspace.withSavedRequest(parentFolderId, toSave);
    workspace = updated;
    tab.markSaved(toSave);
    persistWorkspace(updated, "Saved " + toSave.name());
    saveSession();
  }

  void promptNewFolder() {
    UUID parentId = selectedFolderId();
    nameDialog = new NameDialog("New Folder", "Folder name", "", "Create", name -> {
      Workspace updated = workspace.withNewFolder(parentId, UUID.randomUUID(), name);
      workspace = updated;
      persistWorkspace(updated, "Created folder " + name);
    });
  }

  void promptRenameEntry(WorkspaceEntry entry) {
    if (entry == null) {
      return;
    }
    String kind = entry instanceof WorkspaceEntry.Folder ? "Folder" : "Request";
    nameDialog =
        new NameDialog("Rename " + kind, kind + " name", entry.name(), "Rename", newName -> {
          Workspace updated = workspace.withRenamedEntry(entry.id(), newName);
          workspace = updated;
          syncRenamedRequestTabs(entry.id(), newName);
          persistWorkspace(updated, "Renamed to " + newName);
          saveSession();
        });
  }

  void deleteEntry(WorkspaceEntry entry) {
    if (entry == null) {
      return;
    }
    if (selectedEntry != null && selectedEntry.id().equals(entry.id())) {
      selectedEntry = null;
    }
    Workspace updated = workspace.withDeletedEntry(entry.id());
    workspace = updated;
    persistWorkspace(updated, "Deleted " + entry.name());
  }

  void duplicateEntry(WorkspaceEntry entry) {
    if (!(entry instanceof WorkspaceEntry.SavedRequest saved)) {
      return;
    }
    UUID copyId = UUID.randomUUID();
    Workspace updated = workspace.withDuplicatedRequest(saved.id(), copyId);
    if (updated.equals(workspace)) {
      return;
    }
    workspace = updated;
    var copyEntry = workspace.findEntry(copyId).orElse(null);
    if (copyEntry instanceof WorkspaceEntry.SavedRequest copied) {
      selectedEntry = copied;
      openRequest(copied.request());
      persistWorkspace(updated, "Duplicated " + saved.name());
    }
  }

  void duplicateActiveOrSelectedRequest() {
    if (tabs.main().active().activeTab() instanceof RequestTab rt) {
      HttpRequestSpec copy = rt.spec.withId(UUID.randomUUID()).withName(rt.spec.name() + " (copy)");
      if (workspace.findRequest(rt.spec.id()).isPresent()) {
        var copyEntry = new WorkspaceEntry.SavedRequest(copy);
        Workspace updated = workspace.withInsertedAfter(rt.spec.id(), copyEntry);
        workspace = updated;
        selectedEntry = copyEntry;
        openRequest(copy);
        persistWorkspace(updated, "Duplicated " + rt.spec.name());
      } else {
        openTab(new RequestTab(copy, false));
        message = "Duplicated " + rt.spec.name();
      }
      return;
    }
    if (selectedEntry instanceof WorkspaceEntry.SavedRequest saved) {
      duplicateEntry(saved);
    }
  }

  boolean canDuplicateRequest() {
    return tabs.main().active().activeTab() instanceof RequestTab
        || selectedEntry instanceof WorkspaceEntry.SavedRequest;
  }

  void openCommandPalette() {
    palette.open();
  }

  void openQuickJump() {
    palette.open(PaletteSources.PREFIX);
  }

  void setFolderOpen(UUID folderId, boolean open) {
    Workspace updated = workspace.withFolderOpen(folderId, open);
    workspace = updated;
    persistWorkspace(updated, null);
  }

  boolean canMoveEntry(Tree.Move<WorkspaceEntry> move) {
    return workspace.canMove(move.node().id(), move.target().id(), toWorkspacePlace(move.place()));
  }

  void moveEntry(Tree.Move<WorkspaceEntry> move) {
    Workspace updated = workspace.withMovedEntry(
        move.node().id(), move.target().id(), toWorkspacePlace(move.place()));
    if (updated.equals(workspace)) {
      return;
    }
    workspace = updated;
    selectedEntry = workspace.findEntry(move.node().id()).orElse(move.node());
    persistWorkspace(updated, "Moved " + move.node().name());
  }

  void openImportCurl() {
    importDialog = ImportDialog.curl();
  }

  void openImportOpenApi() {
    importDialog = ImportDialog.openApi();
  }

  void openImportedRequest(HttpRequestSpec spec) {
    openTab(new RequestTab(spec, false));
    message = "Imported cURL request";
  }

  void addImportedFolder(WorkspaceEntry.Folder folder) {
    Workspace updated = workspace.withAddedEntry(selectedFolderId(), folder);
    workspace = updated;
    selectedEntry = folder;
    int count = new Workspace(List.of(folder)).allRequests().size();
    persistWorkspace(
        updated,
        "Imported " + folder.name() + " (" + count + (count == 1 ? " request)" : " requests)"));
  }

  void copyActiveRequestAsCurl() {
    if (tabs.main().active().activeTab() instanceof RequestTab rt) {
      copyAsCurl(rt.spec);
    }
  }

  void copyAsCurl(HttpRequestSpec spec) {
    String command = CurlCodec.format(spec);
    if (app != null && app.clipboard() != null) {
      app.clipboard().write(command);
    }
    message = "Copied cURL command";
  }

  void toggleCookiesEnabled() {
    cookiesEnabled = !cookiesEnabled;
    message = cookiesEnabled ? "Cookie jar enabled" : "Cookie jar paused";
    saveSession();
  }

  void captureResponseCookies(String finalUrl, List<ResponseCookie> responseCookies) {
    URI uri;
    try {
      uri = URI.create(finalUrl);
    } catch (IllegalArgumentException _) {
      return;
    }
    CookieJar updated = cookieJar.withResponseCookies(uri, responseCookies, Instant.now());
    if (updated.equals(cookieJar)) {
      return;
    }
    cookieJar = updated;
    app.background(
        "save cookies",
        () -> {
          services.cookies().save(updated);
          return null;
        },
        _ -> {},
        failure -> message = failure.getMessage());
  }

  void clearCookieJar() {
    cookieJar = CookieJar.EMPTY;
    app.background(
        "clear cookies",
        () -> {
          services.cookies().clear();
          return null;
        },
        _ -> message = "Cookie jar cleared",
        failure -> message = failure.getMessage());
  }

  private static Workspace.Place toWorkspacePlace(Tree.Place place) {
    return switch (place) {
      case BEFORE -> Workspace.Place.BEFORE;
      case AFTER -> Workspace.Place.AFTER;
      case INTO -> Workspace.Place.INTO;
    };
  }

  void promptNewEnvironment() {
    nameDialog = new NameDialog(
        "New Environment", "Environment name (e.g. Local, Staging)", "", "Create", name -> {
          var created = new Environment(UUID.randomUUID(), name, List.of());
          var next = new ArrayList<>(environments);
          next.add(created);
          environments = List.copyOf(next);
          if (activeEnvironment.equals(Environment.EMPTY)) {
            activeEnvironment = created;
          }
          openEnvironment(created);
          persistEnvironments(environments, "Created environment " + name);
          saveSession();
        });
  }

  void openEnvironment(Environment environment) {
    for (var frame : tabs.frames()) {
      for (var group : frame.groups()) {
        var groupTabs = group.tabs();
        for (int i = 0; i < groupTabs.size(); i++) {
          if (groupTabs.get(i) instanceof EnvironmentTab et
              && et.environmentId().equals(environment.id())) {
            tabs.select(group, i);
            return;
          }
        }
      }
    }
    openTab(new EnvironmentTab(environment));
  }

  void saveEnvironmentTab(EnvironmentTab tab) {
    Environment updated = tab.draft;
    var next = new ArrayList<Environment>(environments.size());
    boolean replaced = false;
    for (var env : environments) {
      if (env.id().equals(updated.id())) {
        next.add(updated);
        replaced = true;
      } else {
        next.add(env);
      }
    }
    if (!replaced) {
      next.add(updated);
    }
    environments = List.copyOf(next);
    if (activeEnvironment.id().equals(updated.id())) {
      activeEnvironment = updated;
    }
    tab.markSaved(updated);
    persistEnvironments(environments, "Saved environment " + updated.name());
  }

  void deleteEnvironment(Environment environment) {
    var next = new ArrayList<Environment>(environments.size());
    for (var env : environments) {
      if (!env.id().equals(environment.id())) {
        next.add(env);
      }
    }
    environments = List.copyOf(next);
    if (activeEnvironment.id().equals(environment.id())) {
      activeEnvironment = Environment.EMPTY;
      saveSession();
    }
    persistEnvironments(environments, "Deleted environment " + environment.name());
  }

  void selectEnvironment(Environment environment) {
    activeEnvironment = environment == null ? Environment.EMPTY : environment;
    saveSession();
  }

  List<Environment> environmentChoices() {
    var choices = new ArrayList<Environment>(environments.size() + 1);
    choices.add(Environment.EMPTY);
    choices.addAll(environments);
    return List.copyOf(choices);
  }

  void selectPanel(int next) {
    panel = next;
  }

  void toggleTheme() {
    theme = theme == Theme.DARK ? Theme.LIGHT : Theme.DARK;
    themeCustomized = true;
    saveSession();
  }

  void systemChanged(SystemAppearance appearance) {
    if (appearance == null || themeCustomized) {
      return;
    }
    if (appearance.scheme() == SystemAppearance.Scheme.LIGHT) {
      theme = Theme.LIGHT;
    } else if (appearance.scheme() == SystemAppearance.Scheme.DARK) {
      theme = Theme.DARK;
    }
  }

  void recordHistory(HistoryEntry entry) {
    var updated = new ArrayList<HistoryEntry>(history.size() + 1);
    updated.add(entry);
    updated.addAll(history);
    history = List.copyOf(updated);
    app.background(
        "save history",
        () -> {
          services.history().append(entry);
          return null;
        },
        _ -> {},
        failure -> message = failure.getMessage());
  }

  void clearHistory() {
    history = List.of();
    app.background(
        "clear history",
        () -> {
          services.history().clear();
          return null;
        },
        _ -> message = "History cleared",
        failure -> message = failure.getMessage());
  }

  private void handleTabClosed(AppTab tab) {
    tab.onClose();
    saveSession();
  }

  private void persistWorkspace(Workspace toSave, String confirmation) {
    app.background(
        "save workspace",
        () -> {
          services.workspace().save(toSave);
          return null;
        },
        _ -> {
          if (confirmation != null) {
            message = confirmation;
          }
        },
        failure -> message = failure.getMessage());
  }

  private void persistEnvironments(List<Environment> toSave, String confirmation) {
    app.background(
        "save environments",
        () -> {
          services.environments().save(toSave);
          return null;
        },
        _ -> {
          if (confirmation != null) {
            message = confirmation;
          }
        },
        failure -> message = failure.getMessage());
  }

  private void openTab(AppTab tab) {
    var group = tabs.main().active();
    tabs.add(group, group.tabs().size(), tab);
    if (tab instanceof RequestTab) {
      saveSession();
    }
  }

  private UUID selectedFolderId() {
    return selectedEntry instanceof WorkspaceEntry.Folder folder ? folder.id() : null;
  }

  private void syncRenamedRequestTabs(UUID id, String newName) {
    for (var frame : tabs.frames()) {
      for (var group : frame.groups()) {
        for (var tab : group.tabs()) {
          if (tab instanceof RequestTab rt && rt.spec.id().equals(id)) {
            rt.spec = rt.spec.withName(newName);
            if (rt.savedSpec != null) {
              rt.savedSpec = rt.savedSpec.withName(newName);
            }
          }
        }
      }
    }
  }

  private static String defaultRequestName(HttpRequestSpec spec) {
    if (!spec.url().isBlank()) {
      return spec.url();
    }
    return "New Request";
  }

  private Windows.Handle openDetachedWindow(TabGroups.Frame<AppTab> frame, Window.Options options) {
    AppTab active = frame.active().activeTab();
    String title = active == null ? HooriApi.NAME : active.descriptor().title();
    return app.windows()
        .open(
            title,
            760,
            540,
            options.frameless().icon(HooriApi.ICON),
            HooriApi.provide(new App<>(this, state -> MainFrame.detachedView(state, frame))));
  }
}
