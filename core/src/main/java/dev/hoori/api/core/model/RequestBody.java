package dev.hoori.api.core.model;

import java.util.List;
import java.util.Objects;

/** Payload sent with an HTTP request. */
public sealed interface RequestBody
    permits RequestBody.None, RequestBody.Json, RequestBody.FormUrlEncoded, RequestBody.Raw {

  /** Singleton representing the absence of a request body. */
  None NONE = new None();

  /** No payload is sent. */
  record None() implements RequestBody {}

  /** UTF-8 JSON payload sent with {@code Content-Type: application/json} unless overridden. */
  record Json(String content) implements RequestBody {
    public static final String CONTENT_TYPE = "application/json";

    public Json {
      Objects.requireNonNull(content, "content");
    }
  }

  /**
   * URL-encoded form payload sent with {@code Content-Type: application/x-www-form-urlencoded}
   * unless overridden.
   */
  record FormUrlEncoded(List<KeyValue> fields) implements RequestBody {
    public static final String CONTENT_TYPE = "application/x-www-form-urlencoded";

    public FormUrlEncoded {
      fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
    }
  }

  /** Arbitrary UTF-8 text payload with a customizable {@code Content-Type}. */
  record Raw(String contentType, String content) implements RequestBody {
    public static final String DEFAULT_CONTENT_TYPE = "text/plain";

    public Raw {
      Objects.requireNonNull(contentType, "contentType");
      Objects.requireNonNull(content, "content");
    }
  }
}
