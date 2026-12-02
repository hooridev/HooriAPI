package dev.hoori.api.app;

import static com.rethinkj.ui.El.col;
import static com.rethinkj.ui.El.row;
import static com.rethinkj.ui.kit.Button.button;
import static com.rethinkj.ui.kit.EmptyState.emptyState;
import static com.rethinkj.ui.kit.Label.label;

import com.rethinkj.ui.El;
import com.rethinkj.ui.Key;
import com.rethinkj.ui.Side;
import com.rethinkj.ui.Style;
import com.rethinkj.ui.kit.AppIcon;
import com.rethinkj.ui.kit.Badge;
import com.rethinkj.ui.kit.Button;
import com.rethinkj.ui.kit.Card;
import com.rethinkj.ui.kit.CommandPalette;
import com.rethinkj.ui.kit.Dialog;
import com.rethinkj.ui.kit.Divider;
import com.rethinkj.ui.kit.Icon;
import com.rethinkj.ui.kit.Label;
import com.rethinkj.ui.kit.Menu;
import com.rethinkj.ui.kit.Properties;
import com.rethinkj.ui.kit.Rail;
import com.rethinkj.ui.kit.Select;
import com.rethinkj.ui.kit.Split;
import com.rethinkj.ui.kit.StatusBar;
import com.rethinkj.ui.kit.Symbol;
import com.rethinkj.ui.kit.TabGroups;
import com.rethinkj.ui.kit.Theme;
import com.rethinkj.ui.kit.TitleBar;
import com.rethinkj.ui.kit.Tree;
import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.UpdateChannel;
import dev.hoori.api.core.model.WorkspaceEntry;
import dev.hoori.api.core.secret.Keyring;
import java.util.List;

/** Main application window layout: title bar, tool rail, resizable sidebar, tabs, and status bar. */
final class MainFrame {

  private MainFrame() {}

  static El view(AppState state) {
    Theme t = Theme.CURRENT.get();
    boolean modal = state.aboutOpen || state.nameDialog != null || state.importDialog != null;
    if (modal && state.palette.isOpen()) {
      state.palette.close();
    }
    List<Menu.Item> menus = mainMenus(state, modal);

    El workspaceTabs = tabs(state, state.tabs.main()).key("tabs");
    El content = state.panel < 0
        ? workspaceTabs
        : Split.cards(
                Split.Direction.ROW,
                state.sidebar,
                AppState.DEFAULT_SIDEBAR,
                next -> state.sidebar = next,
                sidebar(state).key("sidebar").label("Sidebar"),
                200,
                workspaceTabs,
                340)
            .grow(1);

    El envSwitcher = Select.select(
            state.environmentChoices(),
            state.activeEnvironment,
            Environment::name,
            state.envSwitcherMenu,
            modal ? null : state::selectEnvironment)
        .key("env-switcher")
        .w(180);

    El search = TitleBar.search(
            "Search requests, environments and commands",
            Menu.shortcutText(new Key("P", Key.CONTROL | Key.SHIFT, false)),
            modal ? null : state::openCommandPalette)
        .key("titlebar-search");

    var rootKeys = modal
        ? Menu.shortcuts(menus)
        : Menu.shortcuts(menus).or(CommandPalette.keys(state.palette));

    El banner = state.updates.banner(state);
    El bodyArea = banner == null
        ? content.grow(1).padding(0, t.space().m(), t.space().m(), 0)
        : col()
            .grow(1)
            .minSize(0, 0)
            .gap(t.space().s())
            .padding(0, t.space().m(), t.space().m(), 0)
            .child(banner)
            .child(content.grow(1));

    El root = col()
        .wFull()
        .hFull()
        .fill(t.surface().window())
        .onKey(rootKeys)
        .child(TitleBar.titleBar(
            AppIcon.appIcon(16, HooriApi.COLOR, Symbol.GLOBE),
            HooriApi.NAME,
            List.of(
                Button.menu(Button.Variant.GHOST, "Menu", state.mainMenu, menus).key("main-menu")),
            search,
            List.of(envSwitcher)))
        .child(row().grow(1).minSize(0, 0).child(rail(state)).child(bodyArea))
        .child(statusBar(state, modal));

    if (state.nameDialog != null) {
      root.overlay(state.nameDialog.view(() -> state.nameDialog = null));
    }
    if (state.importDialog != null) {
      root.overlay(state.importDialog.view(state, () -> state.importDialog = null));
    }
    if (state.aboutOpen) {
      root.overlay(aboutDialog(state));
    }
    if (!modal) {
      root.overlay(CommandPalette.palette(
          state.palette,
          CommandPalette.commands(menus),
          List.of(PaletteSources.requestsAndEnvironments(state))));
    }
    return root;
  }

  static El detachedView(AppState state, TabGroups.Frame<AppTab> frame) {
    Theme t = Theme.CURRENT.get();
    return col()
        .wFull()
        .hFull()
        .fill(t.surface().window())
        .child(TitleBar.titleBar(AppIcon.appIcon(16, HooriApi.COLOR, Symbol.GLOBE), HooriApi.NAME))
        .child(tabs(state, frame)
            .grow(1)
            .padding(0, t.space().m(), t.space().m(), t.space().m()));
  }

  private static List<Menu.Item> mainMenus(AppState state, boolean modal) {
    boolean hasRequestTab = state.tabs.main().active().activeTab() instanceof RequestTab;
    return List.of(
        Menu.submenu(
            "File",
            List.of(
                Menu.item("New Request", modal ? null : state::newRequest)
                    .icon(Symbol.ADD)
                    .shortcut(Key.CONTROL, "N"),
                Menu.item("New Folder...", modal ? null : state::promptNewFolder)
                    .icon(Symbol.FOLDER),
                Menu.item("New Environment...", modal ? null : state::promptNewEnvironment)
                    .icon(Symbol.KEY),
                Menu.separator(),
                Menu.item("Import cURL...", modal ? null : state::openImportCurl)
                    .icon(Symbol.ARROW_IMPORT),
                Menu.item("Import OpenAPI...", modal ? null : state::openImportOpenApi)
                    .icon(Symbol.DOCUMENT_DATA),
                Menu.item(
                        "Copy as cURL",
                        modal || !hasRequestTab ? null : state::copyActiveRequestAsCurl)
                    .icon(Symbol.COPY),
                Menu.item(
                        "Duplicate Request",
                        modal || !state.canDuplicateRequest()
                            ? null
                            : state::duplicateActiveOrSelectedRequest)
                    .icon(Symbol.SQUARE_MULTIPLE)
                    .shortcut(Key.CONTROL, "D"),
                Menu.separator(),
                Menu.item("Save", modal ? null : state::saveActiveTab)
                    .icon(Symbol.SAVE)
                    .shortcut(Key.CONTROL, "S"))),
        Menu.submenu(
            "View",
            List.of(
                Menu.item("Command Palette...", modal ? null : state::openCommandPalette)
                    .icon(Symbol.SEARCH)
                    .shortcut(Key.CONTROL | Key.SHIFT, "P"),
                Menu.item("Go to Request or Environment...", modal ? null : state::openQuickJump)
                    .icon(Symbol.GLOBE)
                    .shortcut(Key.CONTROL, "P"),
                Menu.separator(),
                Menu.item(
                        state.theme == Theme.DARK
                            ? "Switch to Light Theme"
                            : "Switch to Dark Theme",
                        modal ? null : state::toggleTheme)
                    .icon(Symbol.LIGHTBULB),
                Menu.separator(),
                Menu.item("Send & Store Cookies", modal ? null : state::toggleCookiesEnabled)
                    .checked(state.cookiesEnabled),
                Menu.item(
                        "Clear Cookie Jar (" + state.cookieJar.cookies().size() + ")",
                        modal || state.cookieJar.cookies().isEmpty() ? null : state::clearCookieJar)
                    .icon(Symbol.DELETE))),
        Menu.submenu(
            "Help",
            List.of(
                Menu.item(
                        "Check for Updates...",
                        modal ? null : () -> state.updates.checkNow(state, true))
                    .icon(Symbol.ARROW_SYNC),
                Menu.submenu(
                    "Update Channel",
                    List.of(
                        Menu.item(
                                "Stable",
                                modal
                                    ? null
                                    : () -> state.updates.setChannel(state, UpdateChannel.STABLE))
                            .checked(state.updates.channel == UpdateChannel.STABLE),
                        Menu.item(
                                "Nightly",
                                modal
                                    ? null
                                    : () -> state.updates.setChannel(state, UpdateChannel.NIGHTLY))
                            .checked(state.updates.channel == UpdateChannel.NIGHTLY))),
                Menu.separator(),
                Menu.item("About " + HooriApi.NAME, modal ? null : () -> state.aboutOpen = true)
                    .icon(Symbol.INFO))));
  }

  private static El rail(AppState state) {
    return Rail.rail(
        state.rail,
        "Tool windows",
        Side.LEFT,
        List.of(
            Rail.item(Symbol.FOLDER, "Collections").shortcut(Key.CONTROL, "1"),
            Rail.item(Symbol.KEY, "Environments").shortcut(Key.CONTROL, "2"),
            Rail.item(Symbol.HISTORY, "History").shortcut(Key.CONTROL, "3")),
        List.of(),
        state.panel,
        state::selectPanel);
  }

  private static El sidebar(AppState state) {
    return switch (state.panel) {
      case AppState.PANEL_ENVIRONMENTS -> environmentsSidebar(state);
      case AppState.PANEL_HISTORY -> historySidebar(state);
      default -> collectionsSidebar(state);
    };
  }

  private static El collectionsSidebar(AppState state) {
    El body;
    if (state.loadError != null) {
      body = emptyState(Symbol.ERROR_CIRCLE, "Workspace error", state.loadError, null);
    } else if (state.workspace.entries().isEmpty()) {
      body = emptyState(
          Symbol.FOLDER,
          "No collections yet",
          "Create a new HTTP request or folder to organize endpoints locally.",
          button(Button.Variant.PRIMARY, Symbol.ADD, "New Request", state::newRequest));
    } else {
      body = Card.inset(collectionsTree(state)).grow(1);
    }
    return Card.flush(
        Card.toolbar(
            "Collections",
            null,
            Button.icon(Button.Variant.GHOST, Symbol.ADD, "New Request", state::newRequest)
                .key("sidebar-new-request"),
            Button.icon(Button.Variant.GHOST, Symbol.FOLDER, "New Folder", state::promptNewFolder)
                .key("sidebar-new-folder"),
            Button.icon(
                    Button.Variant.GHOST,
                    Symbol.ARROW_IMPORT,
                    "Import OpenAPI",
                    state::openImportOpenApi)
                .key("sidebar-import-openapi"),
            Button.icon(
                    Button.Variant.GHOST,
                    Symbol.SQUARE_MULTIPLE,
                    "Duplicate",
                    state.selectedEntry instanceof WorkspaceEntry.SavedRequest
                        ? () -> state.duplicateEntry(state.selectedEntry)
                        : null)
                .key("sidebar-duplicate"),
            Button.icon(
                    Button.Variant.GHOST,
                    Symbol.EDIT,
                    "Rename",
                    state.selectedEntry == null
                        ? null
                        : () -> state.promptRenameEntry(state.selectedEntry))
                .key("sidebar-rename"),
            Button.icon(
                    Button.Variant.GHOST,
                    Symbol.DELETE,
                    "Delete",
                    state.selectedEntry == null
                        ? null
                        : () -> state.deleteEntry(state.selectedEntry))
                .key("sidebar-delete")),
        Divider.divider(),
        body.grow(1));
  }

  private static El collectionsTree(AppState state) {
    Tree.Model<WorkspaceEntry> model = new Tree.Model<>() {
      @Override
      public List<WorkspaceEntry> roots() {
        return state.workspace.entries();
      }

      @Override
      public Tree.Children<WorkspaceEntry> children(WorkspaceEntry node) {
        return node instanceof WorkspaceEntry.Folder folder
            ? Tree.ready(folder.entries())
            : Tree.ready(List.of());
      }

      @Override
      public boolean isLeaf(WorkspaceEntry node) {
        return node instanceof WorkspaceEntry.SavedRequest;
      }

      @Override
      public String label(WorkspaceEntry node) {
        return switch (node) {
          case WorkspaceEntry.Folder folder -> folder.name();
          case WorkspaceEntry.SavedRequest saved ->
            saved.request().method().name() + "  " + saved.request().name();
        };
      }

      @Override
      public El icon(WorkspaceEntry node) {
        return switch (node) {
          case WorkspaceEntry.Folder folder ->
            Icon.icon(folder.open() ? Symbol.FOLDER_OPEN : Symbol.FOLDER, Icon.Variant.MUTED);
          case WorkspaceEntry.SavedRequest _ -> Icon.icon(Symbol.GLOBE, Icon.Variant.MUTED);
        };
      }

      @Override
      public String key(WorkspaceEntry node) {
        return node.id().toString();
      }
    };

    El tree = Tree.tree(
            model,
            new Tree.Options<WorkspaceEntry>()
                .open(
                    node -> node instanceof WorkspaceEntry.Folder folder && folder.open(),
                    (node, open) -> {
                      if (node instanceof WorkspaceEntry.Folder folder) {
                        state.setFolderOpen(folder.id(), open);
                      }
                    })
                .select(state.selectedEntry, entry -> state.selectedEntry = entry)
                .onActivate(entry -> {
                  if (entry instanceof WorkspaceEntry.SavedRequest saved) {
                    state.openRequest(saved.request());
                  }
                })
                .drag(state.treeDragging, _ -> true, state::canMoveEntry, state::moveEntry))
        .key("collections-tree")
        .label("Collections")
        .grow(1);

    return Menu.contextMenu(tree, state.treeContextMenu, treeContextMenuItems(state));
  }

  private static List<Menu.Item> treeContextMenuItems(AppState state) {
    WorkspaceEntry target = state.selectedEntry;
    if (target == null) {
      return List.of(
          Menu.item("New Request", state::newRequest).icon(Symbol.ADD),
          Menu.item("New Folder...", state::promptNewFolder).icon(Symbol.FOLDER));
    }
    if (target instanceof WorkspaceEntry.SavedRequest saved) {
      return List.of(
          Menu.item("Open", () -> state.openRequest(saved.request())).icon(Symbol.OPEN),
          Menu.item("Duplicate", () -> state.duplicateEntry(target)).icon(Symbol.SQUARE_MULTIPLE),
          Menu.item("Copy as cURL", () -> state.copyAsCurl(saved.request())).icon(Symbol.COPY),
          Menu.item("Rename...", () -> state.promptRenameEntry(target)).icon(Symbol.EDIT),
          Menu.separator(),
          Menu.item("Delete", () -> state.deleteEntry(target)).icon(Symbol.DELETE));
    }
    return List.of(
        Menu.item("New Request", state::newRequest).icon(Symbol.ADD),
        Menu.item("New Folder...", state::promptNewFolder).icon(Symbol.FOLDER),
        Menu.item("Rename...", () -> state.promptRenameEntry(target)).icon(Symbol.EDIT),
        Menu.separator(),
        Menu.item("Delete", () -> state.deleteEntry(target)).icon(Symbol.DELETE));
  }

  private static El environmentsSidebar(AppState state) {
    El body = state.environments.isEmpty()
        ? emptyState(
            Symbol.KEY,
            "No environments",
            "Define local variables such as {{baseUrl}} or secret tokens in the OS keyring.",
            button(
                    Button.Variant.PRIMARY,
                    Symbol.ADD,
                    "New Environment",
                    state::promptNewEnvironment)
                .key("empty-new-environment"))
        : environmentList(state);
    return Card.flush(
        Card.toolbar(
            "Environments",
            null,
            Button.icon(
                    Button.Variant.GHOST,
                    Symbol.ADD,
                    "New Environment",
                    state::promptNewEnvironment)
                .key("sidebar-new-environment")),
        Divider.divider(),
        body.grow(1));
  }

  private static El environmentList(AppState state) {
    Theme t = Theme.CURRENT.get();
    El list = col().wFull().padding(t.space().s()).gap(t.space().xs());
    for (int i = 0; i < state.environments.size(); i++) {
      Environment env = state.environments.get(i);
      boolean active = env.id().equals(state.activeEnvironment.id());
      list.child(row()
          .key("env-item-" + i)
          .wFull()
          .gap(t.space().xs())
          .align(Style.Align.CENTER)
          .child(button(
                  active ? Button.Variant.SECONDARY : Button.Variant.GHOST,
                  Symbol.KEY,
                  env.name(),
                  () -> state.openEnvironment(env))
              .key("env-open-" + i)
              .grow(1))
          .child(
              active
                  ? Badge.badge(Badge.Kind.SUCCESS, "Active")
                  : Button.icon(
                          Button.Variant.GHOST,
                          Symbol.CHECKMARK,
                          "Activate " + env.name(),
                          () -> state.selectEnvironment(env))
                      .key("env-activate-" + i))
          .child(Button.icon(
                  Button.Variant.GHOST,
                  Symbol.DELETE,
                  "Delete " + env.name(),
                  () -> state.deleteEnvironment(env))
              .key("env-delete-" + i)));
    }
    return list.grow(1).scroll().scrollbars(t.scrollbars());
  }

  private static El historySidebar(AppState state) {
    El body;
    if (state.history.isEmpty()) {
      body = emptyState(
          Symbol.HISTORY,
          "No history yet",
          "Executed requests will appear here with status and timing.",
          null);
    } else {
      Theme t = Theme.CURRENT.get();
      El list = col().wFull().padding(t.space().s()).gap(t.space().xs());
      for (int i = 0; i < state.history.size(); i++) {
        var entry = state.history.get(i);
        String title = entry.method().name()
            + " "
            + (entry.statusCode() > 0 ? "[" + entry.statusCode() + "] " : "[ERR] ")
            + entry.url();
        list.child(button(Button.Variant.GHOST, title, () -> state.openHistoryEntry(entry))
            .key("history-item-" + i)
            .wFull());
      }
      body = list.grow(1).scroll().scrollbars(t.scrollbars());
    }
    return Card.flush(
        Card.toolbar(
            "History",
            null,
            Button.icon(
                    Button.Variant.GHOST,
                    Symbol.DELETE,
                    "Clear History",
                    state.history.isEmpty() ? null : state::clearHistory)
                .key("sidebar-clear-history")),
        Divider.divider(),
        body.grow(1));
  }

  private static El tabs(AppState state, TabGroups.Frame<AppTab> frame) {
    return state.tabs.tabs(
        frame,
        AppTab::descriptor,
        tab -> tab == null ? welcome(state) : tab.view(state, state.app));
  }

  private static El welcome(AppState state) {
    Theme t = Theme.CURRENT.get();
    return col()
        .wFull()
        .hFull()
        .center()
        .gap(t.space().m())
        .role("status")
        .label("No tabs open")
        .child(AppIcon.appIcon(48, HooriApi.COLOR, Symbol.GLOBE))
        .child(label(Label.Variant.STRONG, HooriApi.NAME))
        .child(label(Label.Variant.MUTED, "Local-first desktop API client built with rethinkj UI."))
        .child(row()
            .gap(t.space().s())
            .child(button(Button.Variant.PRIMARY, Symbol.ADD, "New Request", state::newRequest)
                .key("welcome-new-request"))
            .child(button(
                    Button.Variant.SECONDARY,
                    Symbol.ARROW_IMPORT,
                    "Import cURL",
                    state::openImportCurl)
                .key("welcome-import-curl"))
            .child(button(
                    Button.Variant.SECONDARY,
                    Symbol.DOCUMENT_DATA,
                    "Import OpenAPI",
                    state::openImportOpenApi)
                .key("welcome-import-openapi"))
            .child(button(
                    Button.Variant.SECONDARY,
                    Symbol.KEY,
                    "New Environment",
                    state::promptNewEnvironment)
                .key("welcome-new-environment")));
  }

  private static El statusBar(AppState state, boolean modal) {
    int count = state.workspace.allRequests().size();
    String workspaceLabel =
        count == 0 ? "Local workspace" : count + (count == 1 ? " request" : " requests");
    StatusBar.State status = state.loadError != null
        ? StatusBar.State.ERROR
        : (state.loaded ? StatusBar.State.OK : StatusBar.State.BUSY);
    boolean keyringReady = state.keyring instanceof Keyring.Available;
    int cookieCount = state.cookieJar.cookies().size();
    String cookieLabel =
        state.cookiesEnabled ? "Cookies: " + cookieCount : "Cookies off (" + cookieCount + ")";
    return StatusBar.statusBar(
        List.of(
            StatusBar.status(status, workspaceLabel, null).key("workspace-status"),
            StatusBar.status(
                    keyringReady ? StatusBar.State.OK : StatusBar.State.IDLE,
                    keyringReady ? "Keyring" : "No keyring",
                    null)
                .key("keyring-status"),
            StatusBar.item(Symbol.SHIELD, cookieLabel, modal ? null : state::toggleCookiesEnabled)
                .key("cookie-jar-status")),
        state.message == null ? null : StatusBar.text(state.message).key("message"),
        List.of(
            StatusBar.item(Symbol.KEY, state.activeEnvironment.name(), null).key("environment"),
            StatusBar.item(null, state.version, modal ? null : () -> state.aboutOpen = true)
                .key("version")));
  }

  private static El aboutDialog(AppState state) {
    El close = button(Button.Variant.PRIMARY, "Close", () -> state.aboutOpen = false);
    El content = Properties.properties(
            List.of(
                Properties.property("Version", state.version),
                Properties.property("UI Framework", "rethinkj UI"),
                Properties.property("License", "MIT License")),
            state.app == null ? null : state.app.clipboard())
        .w(320);
    return Dialog.dialog(
        "About " + HooriApi.NAME,
        content,
        List.of(close),
        () -> state.aboutOpen = false,
        Dialog.options()
            .leading(AppIcon.appIcon(24, HooriApi.COLOR, Symbol.GLOBE))
            .defaultButton(close));
  }
}
