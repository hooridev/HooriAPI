package dev.hoori.api.app;

import com.rethinkj.ui.kit.CommandPalette;
import com.rethinkj.ui.kit.FilterList;
import com.rethinkj.ui.kit.Fuzzy;
import com.rethinkj.ui.kit.Symbol;
import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.WorkspaceEntry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Command Palette source for jumping directly to saved requests and switching environments (with
 * {@code @} alone or alongside menu commands on any non-blank query).
 */
final class PaletteSources {

  static final String PREFIX = "@";
  static final String GROUP = "Requests & Environments";

  private PaletteSources() {}

  static CommandPalette.Source requestsAndEnvironments(AppState state) {
    return new CommandPalette.Source(
            PREFIX,
            "to open a request or switch environment",
            FilterList.Entries.by(query -> entries(state, query)))
        .everywhere(GROUP);
  }

  private record Scored(FilterList.Entry entry, int score, int tieBreaker) {}

  private static List<FilterList.Entry> entries(AppState state, String query) {
    String q = query == null ? "" : query.trim();
    var scored = new ArrayList<Scored>();

    collectRequests(state, state.workspace.entries(), "", q, scored);
    collectEnvironments(state, q, scored);

    scored.sort(
        Comparator.comparingInt(Scored::score).reversed().thenComparingInt(Scored::tieBreaker));

    var result = new ArrayList<FilterList.Entry>(scored.size());
    for (var item : scored) {
      result.add(item.entry());
    }
    return result;
  }

  private static void collectRequests(
      AppState state,
      List<WorkspaceEntry> list,
      String folderPath,
      String query,
      List<Scored> out) {
    for (var entry : list) {
      switch (entry) {
        case WorkspaceEntry.Folder folder -> {
          String nextPath =
              folderPath.isEmpty() ? folder.name() : folderPath + " / " + folder.name();
          collectRequests(state, folder.entries(), nextPath, query, out);
        }
        case WorkspaceEntry.SavedRequest saved -> {
          HttpRequestSpec req = saved.request();
          String title = req.method().name() + "  " + req.name();
          String searchable = title + " " + req.url() + " " + folderPath;
          int score = query.isEmpty() ? 1 : Fuzzy.score(query, searchable);
          if (score != Fuzzy.NO_MATCH) {
            String detail = folderPath.isEmpty() ? req.url() : folderPath + " — " + req.url();
            FilterList.Entry item = new FilterList.Entry(
                title, Symbol.GLOBE, detail, null, "Requests", () -> state.openRequest(req));
            out.add(new Scored(item, score, 0));
          }
        }
      }
    }
  }

  private static void collectEnvironments(AppState state, String query, List<Scored> out) {
    if (state.environments.isEmpty()) {
      return;
    }
    for (Environment env : state.environmentChoices()) {
      String searchable = env.name() + " environment";
      int score = query.isEmpty() ? 0 : Fuzzy.score(query, searchable);
      if (score != Fuzzy.NO_MATCH) {
        boolean active = env.id().equals(state.activeEnvironment.id());
        FilterList.Entry item = new FilterList.Entry(
                env.name(),
                Symbol.KEY,
                active ? "Active environment" : "Switch environment",
                null,
                "Environments",
                () -> state.selectEnvironment(env))
            .checked(active);
        out.add(new Scored(item, score, 1));
      }
    }
  }
}
