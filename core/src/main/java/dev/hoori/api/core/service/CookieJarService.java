package dev.hoori.api.core.service;

import dev.hoori.api.core.model.CookieJar;

/** Loads and persists HooriAPI's domain-based {@link CookieJar} locally. */
public interface CookieJarService {

  /** Loads stored cookies, returning {@link CookieJar#EMPTY} when none exist yet. */
  CookieJar load() throws ServiceException;

  /** Replaces stored cookies atomically. */
  void save(CookieJar cookieJar) throws ServiceException;

  /** Clears all stored cookies. */
  void clear() throws ServiceException;
}
