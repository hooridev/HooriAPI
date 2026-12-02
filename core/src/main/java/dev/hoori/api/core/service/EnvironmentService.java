package dev.hoori.api.core.service;

import dev.hoori.api.core.model.Environment;
import java.util.List;

/**
 * Loads and persists user-defined {@link Environment}s. Implementations may block on local storage
 * and must never be called on the UI thread.
 */
public interface EnvironmentService {

  /** Loads all saved environments, returning an empty list when none exist yet. */
  List<Environment> load() throws ServiceException;

  /** Replaces all persisted environments atomically. */
  void save(List<Environment> environments) throws ServiceException;
}
