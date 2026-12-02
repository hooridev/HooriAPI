package dev.hoori.api.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Root of the user's saved collections and requests. */
public record Workspace(List<WorkspaceEntry> entries) {

  /** Empty workspace with no folders or requests. */
  public static final Workspace EMPTY = new Workspace(List.of());

  /** Where a moved entry is placed relative to a target entry in the tree. */
  public enum Place {
    BEFORE,
    AFTER,
    INTO
  }

  public Workspace {
    entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
  }

  /** Returns all saved requests across all folders in depth-first display order. */
  public List<HttpRequestSpec> allRequests() {
    var result = new ArrayList<HttpRequestSpec>();
    collectRequests(entries, result);
    return List.copyOf(result);
  }

  /** Finds a saved request by its ID anywhere in the workspace tree. */
  public Optional<HttpRequestSpec> findRequest(UUID id) {
    Objects.requireNonNull(id, "id");
    return findRequestIn(entries, id);
  }

  /** Finds any folder or saved request by its ID anywhere in the workspace tree. */
  public Optional<WorkspaceEntry> findEntry(UUID id) {
    Objects.requireNonNull(id, "id");
    return findEntryIn(entries, id);
  }

  /**
   * Updates an existing saved request with matching ID in place, or appends a new entry to {@code
   * parentFolderId} (or the root when {@code parentFolderId} is null or not found).
   */
  public Workspace withSavedRequest(UUID parentFolderId, HttpRequestSpec request) {
    Objects.requireNonNull(request, "request");
    if (findRequest(request.id()).isPresent()) {
      return new Workspace(replaceRequest(entries, request));
    }
    var added = new WorkspaceEntry.SavedRequest(request);
    if (parentFolderId == null) {
      return new Workspace(appendEntry(entries, added));
    }
    var updated = insertIntoFolder(entries, parentFolderId, added);
    return new Workspace(updated != null ? updated : appendEntry(entries, added));
  }

  /** Appends an entire entry (such as an imported folder) to {@code parentFolderId} or the root. */
  public Workspace withAddedEntry(UUID parentFolderId, WorkspaceEntry entry) {
    Objects.requireNonNull(entry, "entry");
    if (parentFolderId == null) {
      return new Workspace(appendEntry(entries, entry));
    }
    var updated = insertIntoFolder(entries, parentFolderId, entry);
    return new Workspace(updated != null ? updated : appendEntry(entries, entry));
  }

  /** Creates a new open folder inside {@code parentFolderId}, or at the root if null. */
  public Workspace withNewFolder(UUID parentFolderId, UUID folderId, String name) {
    Objects.requireNonNull(folderId, "folderId");
    Objects.requireNonNull(name, "name");
    var folder = new WorkspaceEntry.Folder(folderId, name, true, List.of());
    return withAddedEntry(parentFolderId, folder);
  }

  /** Renames a folder or saved request matching {@code id}. */
  public Workspace withRenamedEntry(UUID id, String newName) {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(newName, "newName");
    return new Workspace(renameEntry(entries, id, newName));
  }

  /** Removes a folder (including its children) or saved request matching {@code id}. */
  public Workspace withDeletedEntry(UUID id) {
    Objects.requireNonNull(id, "id");
    return new Workspace(deleteEntry(entries, id));
  }

  /**
   * Duplicates a saved request matching {@code requestId} under {@code duplicateId} with {@code "
   * (copy)"} appended to its name, inserting it immediately after the original.
   */
  public Workspace withDuplicatedRequest(UUID requestId, UUID duplicateId) {
    Objects.requireNonNull(requestId, "requestId");
    Objects.requireNonNull(duplicateId, "duplicateId");
    return findRequest(requestId)
        .map(orig -> withInsertedAfter(
            requestId,
            new WorkspaceEntry.SavedRequest(
                orig.withId(duplicateId).withName(orig.name() + " (copy)"))))
        .orElse(this);
  }

  /** Inserts {@code added} immediately after {@code anchorId} in the workspace tree. */
  public Workspace withInsertedAfter(UUID anchorId, WorkspaceEntry added) {
    Objects.requireNonNull(anchorId, "anchorId");
    Objects.requireNonNull(added, "added");
    List<WorkspaceEntry> updated = insertAfter(entries, anchorId, added);
    return updated == null ? this : new Workspace(updated);
  }

  /** Updates the expanded/collapsed state of a folder matching {@code folderId}. */
  public Workspace withFolderOpen(UUID folderId, boolean open) {
    Objects.requireNonNull(folderId, "folderId");
    return new Workspace(setFolderOpen(entries, folderId, open));
  }

  /** Returns whether {@code sourceId} can legally be moved relative to {@code targetId}. */
  public boolean canMove(UUID sourceId, UUID targetId, Place place) {
    Objects.requireNonNull(sourceId, "sourceId");
    Objects.requireNonNull(targetId, "targetId");
    Objects.requireNonNull(place, "place");
    if (sourceId.equals(targetId)) {
      return false;
    }
    var source = findEntry(sourceId);
    var target = findEntry(targetId);
    if (source.isEmpty() || target.isEmpty()) {
      return false;
    }
    if (place == Place.INTO && !(target.get() instanceof WorkspaceEntry.Folder)) {
      return false;
    }
    return !(source.get() instanceof WorkspaceEntry.Folder folder
        && findEntryIn(folder.entries(), targetId).isPresent());
  }

  /**
   * Moves {@code sourceId} before, after, or into {@code targetId}. Returns this workspace
   * unchanged when {@link #canMove(UUID, UUID, Place)} is false.
   */
  public Workspace withMovedEntry(UUID sourceId, UUID targetId, Place place) {
    if (!canMove(sourceId, targetId, place)) {
      return this;
    }
    WorkspaceEntry moved = findEntry(sourceId).orElseThrow();
    List<WorkspaceEntry> withoutSource = deleteEntry(entries, sourceId);
    List<WorkspaceEntry> placed = insertRelative(withoutSource, targetId, place, moved);
    return placed == null ? this : new Workspace(placed);
  }

  private static void collectRequests(List<WorkspaceEntry> list, List<HttpRequestSpec> out) {
    for (var entry : list) {
      switch (entry) {
        case WorkspaceEntry.Folder folder -> collectRequests(folder.entries(), out);
        case WorkspaceEntry.SavedRequest saved -> out.add(saved.request());
      }
    }
  }

  private static Optional<HttpRequestSpec> findRequestIn(List<WorkspaceEntry> list, UUID id) {
    for (var entry : list) {
      switch (entry) {
        case WorkspaceEntry.SavedRequest saved -> {
          if (saved.id().equals(id)) {
            return Optional.of(saved.request());
          }
        }
        case WorkspaceEntry.Folder folder -> {
          var found = findRequestIn(folder.entries(), id);
          if (found.isPresent()) {
            return found;
          }
        }
      }
    }
    return Optional.empty();
  }

  private static Optional<WorkspaceEntry> findEntryIn(List<WorkspaceEntry> list, UUID id) {
    for (var entry : list) {
      if (entry.id().equals(id)) {
        return Optional.of(entry);
      }
      if (entry instanceof WorkspaceEntry.Folder folder) {
        var found = findEntryIn(folder.entries(), id);
        if (found.isPresent()) {
          return found;
        }
      }
    }
    return Optional.empty();
  }

  private static List<WorkspaceEntry> appendEntry(List<WorkspaceEntry> list, WorkspaceEntry entry) {
    var next = new ArrayList<WorkspaceEntry>(list.size() + 1);
    next.addAll(list);
    next.add(entry);
    return List.copyOf(next);
  }

  private static List<WorkspaceEntry> insertIntoFolder(
      List<WorkspaceEntry> list, UUID folderId, WorkspaceEntry entry) {
    var next = new ArrayList<WorkspaceEntry>(list.size());
    boolean inserted = false;
    for (var item : list) {
      if (item instanceof WorkspaceEntry.Folder folder) {
        if (folder.id().equals(folderId)) {
          next.add(new WorkspaceEntry.Folder(
              folder.id(), folder.name(), true, appendEntry(folder.entries(), entry)));
          inserted = true;
        } else {
          var childUpdated = insertIntoFolder(folder.entries(), folderId, entry);
          if (childUpdated != null) {
            next.add(
                new WorkspaceEntry.Folder(folder.id(), folder.name(), folder.open(), childUpdated));
            inserted = true;
          } else {
            next.add(folder);
          }
        }
      } else {
        next.add(item);
      }
    }
    return inserted ? List.copyOf(next) : null;
  }

  private static List<WorkspaceEntry> insertRelative(
      List<WorkspaceEntry> list, UUID targetId, Place place, WorkspaceEntry moved) {
    var next = new ArrayList<WorkspaceEntry>(list.size() + 1);
    boolean inserted = false;
    for (var item : list) {
      if (item.id().equals(targetId)) {
        switch (place) {
          case BEFORE -> {
            next.add(moved);
            next.add(item);
          }
          case AFTER -> {
            next.add(item);
            next.add(moved);
          }
          case INTO -> {
            var folder = (WorkspaceEntry.Folder) item;
            next.add(new WorkspaceEntry.Folder(
                folder.id(), folder.name(), true, appendEntry(folder.entries(), moved)));
          }
        }
        inserted = true;
      } else if (item instanceof WorkspaceEntry.Folder folder) {
        var childUpdated = insertRelative(folder.entries(), targetId, place, moved);
        if (childUpdated != null) {
          next.add(
              new WorkspaceEntry.Folder(folder.id(), folder.name(), folder.open(), childUpdated));
          inserted = true;
        } else {
          next.add(folder);
        }
      } else {
        next.add(item);
      }
    }
    return inserted ? List.copyOf(next) : null;
  }

  private static List<WorkspaceEntry> replaceRequest(
      List<WorkspaceEntry> list, HttpRequestSpec request) {
    var next = new ArrayList<WorkspaceEntry>(list.size());
    for (var entry : list) {
      next.add(
          switch (entry) {
            case WorkspaceEntry.SavedRequest saved ->
              saved.id().equals(request.id()) ? new WorkspaceEntry.SavedRequest(request) : saved;
            case WorkspaceEntry.Folder folder ->
              new WorkspaceEntry.Folder(
                  folder.id(),
                  folder.name(),
                  folder.open(),
                  replaceRequest(folder.entries(), request));
          });
    }
    return List.copyOf(next);
  }

  private static List<WorkspaceEntry> renameEntry(
      List<WorkspaceEntry> list, UUID id, String newName) {
    var next = new ArrayList<WorkspaceEntry>(list.size());
    for (var entry : list) {
      next.add(
          switch (entry) {
            case WorkspaceEntry.SavedRequest saved ->
              saved.id().equals(id)
                  ? new WorkspaceEntry.SavedRequest(saved.request().withName(newName))
                  : saved;
            case WorkspaceEntry.Folder folder ->
              new WorkspaceEntry.Folder(
                  folder.id(),
                  folder.id().equals(id) ? newName : folder.name(),
                  folder.open(),
                  renameEntry(folder.entries(), id, newName));
          });
    }
    return List.copyOf(next);
  }

  private static List<WorkspaceEntry> deleteEntry(List<WorkspaceEntry> list, UUID id) {
    var next = new ArrayList<WorkspaceEntry>(list.size());
    for (var entry : list) {
      if (entry.id().equals(id)) {
        continue;
      }
      if (entry instanceof WorkspaceEntry.Folder folder) {
        next.add(new WorkspaceEntry.Folder(
            folder.id(), folder.name(), folder.open(), deleteEntry(folder.entries(), id)));
      } else {
        next.add(entry);
      }
    }
    return List.copyOf(next);
  }

  private static List<WorkspaceEntry> insertAfter(
      List<WorkspaceEntry> list, UUID anchorId, WorkspaceEntry added) {
    var next = new ArrayList<WorkspaceEntry>(list.size() + 1);
    boolean inserted = false;
    for (var entry : list) {
      if (entry.id().equals(anchorId)) {
        next.add(entry);
        next.add(added);
        inserted = true;
      } else if (entry instanceof WorkspaceEntry.Folder folder) {
        var childUpdated = insertAfter(folder.entries(), anchorId, added);
        if (childUpdated != null) {
          next.add(
              new WorkspaceEntry.Folder(folder.id(), folder.name(), folder.open(), childUpdated));
          inserted = true;
        } else {
          next.add(folder);
        }
      } else {
        next.add(entry);
      }
    }
    return inserted ? List.copyOf(next) : null;
  }

  private static List<WorkspaceEntry> setFolderOpen(
      List<WorkspaceEntry> list, UUID folderId, boolean open) {
    var next = new ArrayList<WorkspaceEntry>(list.size());
    for (var entry : list) {
      if (entry instanceof WorkspaceEntry.Folder folder) {
        boolean nextOpen = folder.id().equals(folderId) ? open : folder.open();
        next.add(new WorkspaceEntry.Folder(
            folder.id(), folder.name(), nextOpen, setFolderOpen(folder.entries(), folderId, open)));
      } else {
        next.add(entry);
      }
    }
    return List.copyOf(next);
  }
}
