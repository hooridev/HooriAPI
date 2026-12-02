package dev.hoori.api.core.model;

/** Standard HTTP request methods supported by HooriAPI. */
public enum HttpMethod {
  GET,
  POST,
  PUT,
  PATCH,
  DELETE,
  HEAD,
  OPTIONS;

  /** Whether this method typically carries a request body. */
  public boolean allowsBody() {
    return this == POST || this == PUT || this == PATCH || this == DELETE;
  }
}
