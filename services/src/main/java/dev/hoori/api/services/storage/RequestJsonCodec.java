package dev.hoori.api.services.storage;

import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import dev.hoori.api.core.service.ServiceException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Shared tree-model serializer/deserializer for {@link HttpRequestSpec} across local JSON stores. */
final class RequestJsonCodec {

  private static final String ID = "id";
  private static final String NAME = "name";
  private static final String METHOD = "method";
  private static final String URL = "url";
  private static final String QUERY_PARAMS = "queryParams";
  private static final String HEADERS = "headers";
  private static final String AUTH = "auth";
  private static final String AUTH_TYPE = "type";
  private static final String AUTH_NONE = "none";
  private static final String AUTH_BEARER = "bearer";
  private static final String AUTH_BASIC = "basic";
  private static final String AUTH_API_KEY = "apiKey";
  private static final String TOKEN = "token";
  private static final String USERNAME = "username";
  private static final String PASSWORD = "password";
  private static final String LOCATION = "location";
  private static final String BODY = "body";
  private static final String BODY_TYPE = "type";
  private static final String BODY_NONE = "none";
  private static final String BODY_JSON = "json";
  private static final String BODY_FORM = "form";
  private static final String BODY_RAW = "raw";
  private static final String FIELDS = "fields";
  private static final String CONTENT_TYPE = "contentType";
  private static final String CONTENT = "content";
  private static final String TIMEOUT_MS = "timeoutMs";
  private static final String VALUE = "value";
  private static final String ENABLED = "enabled";

  private RequestJsonCodec() {}

  static HttpRequestSpec readRequest(JsonFile store, JsonNode node) throws ServiceException {
    UUID id = parseUuid(store, store.requiredText(node, ID));
    String name = store.requiredText(node, NAME);
    HttpMethod method = parseMethod(store, store.requiredText(node, METHOD));
    String url = store.requiredText(node, URL);
    List<KeyValue> params = readKeyValues(store, store.requiredArray(node, QUERY_PARAMS));
    List<KeyValue> headers = readKeyValues(store, store.requiredArray(node, HEADERS));
    RequestAuth auth = node.has(AUTH) ? readAuth(store, node.get(AUTH)) : RequestAuth.NONE;
    RequestBody body = readBody(store, node.get(BODY));
    long timeoutMs = store.requiredLong(node, TIMEOUT_MS);
    if (timeoutMs <= 0) {
      throw store.unreadable("request timeoutMs must be positive");
    }
    return new HttpRequestSpec(
        id, name, method, url, params, headers, auth, body, Duration.ofMillis(timeoutMs));
  }

  static ObjectNode writeRequest(HttpRequestSpec request) {
    ObjectNode obj = JsonFile.newObject();
    obj.put(ID, request.id().toString());
    obj.put(NAME, request.name());
    obj.put(METHOD, request.method().name());
    obj.put(URL, request.url());
    obj.set(QUERY_PARAMS, writeKeyValues(request.queryParams()));
    obj.set(HEADERS, writeKeyValues(request.headers()));
    obj.set(AUTH, writeAuth(request.auth()));
    obj.set(BODY, writeBody(request.body()));
    obj.put(TIMEOUT_MS, request.timeout().toMillis());
    return obj;
  }

  private static List<KeyValue> readKeyValues(JsonFile store, ArrayNode array)
      throws ServiceException {
    var list = new ArrayList<KeyValue>(array.size());
    for (JsonNode item : array) {
      if (!item.isObject()) {
        throw store.unreadable("key-value entry must be an object");
      }
      list.add(new KeyValue(
          store.requiredText(item, NAME),
          store.requiredText(item, VALUE),
          store.requiredBoolean(item, ENABLED)));
    }
    return List.copyOf(list);
  }

  private static RequestAuth readAuth(JsonFile store, JsonNode node) throws ServiceException {
    if (node == null || !node.isObject()) {
      throw store.unreadable("request auth must be an object");
    }
    String type = store.requiredText(node, AUTH_TYPE);
    return switch (type) {
      case AUTH_NONE -> RequestAuth.NONE;
      case AUTH_BEARER -> new RequestAuth.Bearer(store.requiredText(node, TOKEN));
      case AUTH_BASIC ->
        new RequestAuth.Basic(
            store.requiredText(node, USERNAME), store.requiredText(node, PASSWORD));
      case AUTH_API_KEY ->
        new RequestAuth.ApiKey(
            store.requiredText(node, NAME),
            store.requiredText(node, VALUE),
            parseApiKeyLocation(store, store.requiredText(node, LOCATION)));
      default -> throw store.unreadable("unknown auth type '" + type + "'");
    };
  }

  private static RequestBody readBody(JsonFile store, JsonNode node) throws ServiceException {
    if (node == null || !node.isObject()) {
      throw store.unreadable("request body must be an object");
    }
    String type = store.requiredText(node, BODY_TYPE);
    return switch (type) {
      case BODY_NONE -> RequestBody.NONE;
      case BODY_JSON -> new RequestBody.Json(store.requiredText(node, CONTENT));
      case BODY_FORM ->
        new RequestBody.FormUrlEncoded(readKeyValues(store, store.requiredArray(node, FIELDS)));
      case BODY_RAW ->
        new RequestBody.Raw(
            store.requiredText(node, CONTENT_TYPE), store.requiredText(node, CONTENT));
      default -> throw store.unreadable("unknown body type '" + type + "'");
    };
  }

  private static ArrayNode writeKeyValues(List<KeyValue> list) {
    ArrayNode array = JsonFile.newArray();
    for (var kv : list) {
      ObjectNode obj = JsonFile.newObject();
      obj.put(NAME, kv.name());
      obj.put(VALUE, kv.value());
      obj.put(ENABLED, kv.enabled());
      array.add(obj);
    }
    return array;
  }

  private static ObjectNode writeAuth(RequestAuth auth) {
    ObjectNode obj = JsonFile.newObject();
    switch (auth) {
      case RequestAuth.None _ -> obj.put(AUTH_TYPE, AUTH_NONE);
      case RequestAuth.Bearer bearer -> {
        obj.put(AUTH_TYPE, AUTH_BEARER);
        obj.put(TOKEN, bearer.token());
      }
      case RequestAuth.Basic basic -> {
        obj.put(AUTH_TYPE, AUTH_BASIC);
        obj.put(USERNAME, basic.username());
        obj.put(PASSWORD, basic.password());
      }
      case RequestAuth.ApiKey apiKey -> {
        obj.put(AUTH_TYPE, AUTH_API_KEY);
        obj.put(NAME, apiKey.name());
        obj.put(VALUE, apiKey.value());
        obj.put(LOCATION, apiKey.location().name());
      }
    }
    return obj;
  }

  private static ObjectNode writeBody(RequestBody body) {
    ObjectNode obj = JsonFile.newObject();
    switch (body) {
      case RequestBody.None _ -> obj.put(BODY_TYPE, BODY_NONE);
      case RequestBody.Json json -> {
        obj.put(BODY_TYPE, BODY_JSON);
        obj.put(CONTENT, json.content());
      }
      case RequestBody.FormUrlEncoded form -> {
        obj.put(BODY_TYPE, BODY_FORM);
        obj.set(FIELDS, writeKeyValues(form.fields()));
      }
      case RequestBody.Raw raw -> {
        obj.put(BODY_TYPE, BODY_RAW);
        obj.put(CONTENT_TYPE, raw.contentType());
        obj.put(CONTENT, raw.content());
      }
    }
    return obj;
  }

  static UUID parseUuid(JsonFile store, String raw) throws ServiceException {
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException _) {
      throw store.unreadable("invalid UUID '" + raw + "'");
    }
  }

  private static HttpMethod parseMethod(JsonFile store, String raw) throws ServiceException {
    try {
      return HttpMethod.valueOf(raw);
    } catch (IllegalArgumentException _) {
      throw store.unreadable("unknown HTTP method '" + raw + "'");
    }
  }

  private static RequestAuth.ApiKeyLocation parseApiKeyLocation(JsonFile store, String raw)
      throws ServiceException {
    try {
      return RequestAuth.ApiKeyLocation.valueOf(raw);
    } catch (IllegalArgumentException _) {
      throw store.unreadable("unknown API key location '" + raw + "'");
    }
  }
}
