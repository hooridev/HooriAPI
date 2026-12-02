package dev.hoori.api.core.service;

import java.io.Serial;

/** Checked failure reported by a HooriAPI service when storage or execution cannot complete. */
public class ServiceException extends Exception {

  @Serial
  private static final long serialVersionUID = 1L;

  public ServiceException(String message) {
    super(message);
  }

  public ServiceException(String message, Throwable cause) {
    super(message, cause);
  }
}
