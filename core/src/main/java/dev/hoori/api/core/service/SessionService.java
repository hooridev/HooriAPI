package dev.hoori.api.core.service;

import dev.hoori.api.core.model.SessionState;

/** Loads and persists open tabs and UI preferences across restarts. */
public interface SessionService {

  /** Loads the saved session state, returning {@link SessionState#DEFAULT} when absent. */
  SessionState load() throws ServiceException;

  /** Persists the current session state atomically. */
  void save(SessionState session) throws ServiceException;
}
