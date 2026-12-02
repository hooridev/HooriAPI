package dev.hoori.api.core.service;

import dev.hoori.api.core.model.HistoryEntry;
import java.util.List;

/**
 * Stores recent HTTP request executions locally. Implementations may block on disk I/O and must
 * never be called on the UI thread.
 */
public interface HistoryService {

  /** Loads stored history entries, newest first. */
  List<HistoryEntry> load() throws ServiceException;

  /** Records a completed execution at the front of the history, trimming older entries past the cap. */
  void append(HistoryEntry entry) throws ServiceException;

  /** Removes all stored history entries. */
  void clear() throws ServiceException;
}
