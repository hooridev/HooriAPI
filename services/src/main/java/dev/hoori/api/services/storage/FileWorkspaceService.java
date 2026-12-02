package dev.hoori.api.services.storage;

import dev.hoori.api.core.model.Workspace;
import dev.hoori.api.core.model.WorkspaceEntry;
import dev.hoori.api.core.service.ServiceException;
import dev.hoori.api.core.service.WorkspaceService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Local JSON file implementation of {@link WorkspaceService} backed by {@value #FILE}. */
public final class FileWorkspaceService implements WorkspaceService {

  public static final String FILE = "workspace.json";

  private static final int SCHEMA_VERSION = 1;
  private static final long MAX_SIZE = 16L << 20;
  private static final int MAX_DEPTH = 64;

  private static final String KIND = "kind";
  private static final String FOLDER = "folder";
  private static final String REQUEST = "request";
  private static final String ID = "id";
  private static final String NAME = "name";
  private static final String OPEN = "open";
  private static final String ENTRIES = "entries";

  private final JsonFile store;

  public FileWorkspaceService(Path configFolder) {
    this.store = new JsonFile(configFolder, FILE, "workspace", MAX_SIZE);
  }

  @Override
  public Workspace load() throws ServiceException {
    ObjectNode root = store.readRoot(SCHEMA_VERSION);
    if (root == null) {
      return Workspace.EMPTY;
    }
    return new Workspace(readEntries(store.requiredArray(root, ENTRIES), 0));
  }

  @Override
  public void save(Workspace workspace) throws ServiceException {
    Objects.requireNonNull(workspace, "workspace");
    ObjectNode root = JsonFile.newObject();
    root.set(ENTRIES, writeEntries(workspace.entries()));
    store.writeRoot(SCHEMA_VERSION, root);
  }

  private List<WorkspaceEntry> readEntries(ArrayNode array, int depth) throws ServiceException {
    if (depth > MAX_DEPTH) {
      throw store.unreadable("folder nesting exceeds " + MAX_DEPTH + " levels");
    }
    var entries = new ArrayList<WorkspaceEntry>(array.size());
    for (JsonNode item : array) {
      if (!item.isObject()) {
        throw store.unreadable("workspace entry must be an object");
      }
      String kind = store.requiredText(item, KIND);
      switch (kind) {
        case FOLDER -> entries.add(readFolder(item, depth));
        case REQUEST ->
          entries.add(new WorkspaceEntry.SavedRequest(RequestJsonCodec.readRequest(store, item)));
        default -> throw store.unreadable("unknown entry kind '" + kind + "'");
      }
    }
    return List.copyOf(entries);
  }

  private WorkspaceEntry.Folder readFolder(JsonNode node, int depth) throws ServiceException {
    return new WorkspaceEntry.Folder(
        RequestJsonCodec.parseUuid(store, store.requiredText(node, ID)),
        store.requiredText(node, NAME),
        store.requiredBoolean(node, OPEN),
        readEntries(store.requiredArray(node, ENTRIES), depth + 1));
  }

  private ArrayNode writeEntries(List<WorkspaceEntry> entries) {
    ArrayNode array = JsonFile.newArray();
    for (var entry : entries) {
      array.add(
          switch (entry) {
            case WorkspaceEntry.Folder folder -> {
              ObjectNode obj = JsonFile.newObject();
              obj.put(KIND, FOLDER);
              obj.put(ID, folder.id().toString());
              obj.put(NAME, folder.name());
              obj.put(OPEN, folder.open());
              obj.set(ENTRIES, writeEntries(folder.entries()));
              yield obj;
            }
            case WorkspaceEntry.SavedRequest saved -> {
              ObjectNode obj = RequestJsonCodec.writeRequest(saved.request());
              obj.put(KIND, REQUEST);
              yield obj;
            }
          });
    }
    return array;
  }
}
