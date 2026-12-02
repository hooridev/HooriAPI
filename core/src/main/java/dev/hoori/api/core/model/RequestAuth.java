package dev.hoori.api.core.model;

import java.util.Objects;

/** Authentication strategy applied when executing an {@link HttpRequestSpec}. */
public sealed interface RequestAuth
    permits RequestAuth.None, RequestAuth.Bearer, RequestAuth.Basic, RequestAuth.ApiKey {

  /** Singleton representing no authentication. */
  None NONE = new None();

  /** Where an API key is attached to the outgoing request. */
  enum ApiKeyLocation {
    HEADER,
    QUERY
  }

  /** No authentication header or parameter is added. */
  record None() implements RequestAuth {}

  /** Bearer token sent as {@code Authorization: Bearer <token>}. */
  record Bearer(String token) implements RequestAuth {
    public Bearer {
      Objects.requireNonNull(token, "token");
    }
  }

  /** HTTP Basic authentication encoded as {@code Authorization: Basic <base64(user:pass)>}. */
  record Basic(String username, String password) implements RequestAuth {
    public Basic {
      Objects.requireNonNull(username, "username");
      Objects.requireNonNull(password, "password");
    }
  }

  /** API key sent either as an HTTP header or as a query parameter. */
  record ApiKey(String name, String value, ApiKeyLocation location) implements RequestAuth {
    public ApiKey {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(location, "location");
    }
  }
}
