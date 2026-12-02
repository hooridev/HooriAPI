package dev.hoori.api.core.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** An item in a HooriAPI workspace tree: either a folder or a saved request. */
public sealed interface WorkspaceEntry permits WorkspaceEntry.Folder, WorkspaceEntry.SavedRequest {

  /** Unique identifier of this entry. */
  UUID id();

  /** Display name shown in the workspace tree. */
  String name();

  /** A folder grouping nested folders and saved requests. */
  record Folder(UUID id, String name, boolean open, List<WorkspaceEntry> entries)
      implements WorkspaceEntry {

    public Folder {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(name, "name");
      entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
    }
  }

  /** A saved HTTP request entry. */
  record SavedRequest(HttpRequestSpec request) implements WorkspaceEntry {

    public SavedRequest {
      Objects.requireNonNull(request, "request");
    }

    @Override
    public UUID id() {
      return request.id();
    }

    @Override
    public String name() {
      return request.name();
    }
  }
}
