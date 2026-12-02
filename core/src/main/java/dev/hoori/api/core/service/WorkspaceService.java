package dev.hoori.api.core.service;

import dev.hoori.api.core.model.Workspace;

/**
 * Loads and persists the user's {@link Workspace} of folders and saved requests. Implementations
 * may block on local storage and must never be called on the UI thread.
 */
public interface WorkspaceService {

  /** Loads the workspace, returning {@link Workspace#EMPTY} when none has been saved yet. */
  Workspace load() throws ServiceException;

  /** Replaces the persisted workspace atomically. */
  void save(Workspace workspace) throws ServiceException;
}
