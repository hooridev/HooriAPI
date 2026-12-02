package dev.hoori.api.services.storage;

import dev.hoori.api.core.model.CookieJar;
import dev.hoori.api.core.model.CookieJarEntry;
import dev.hoori.api.core.service.CookieJarService;
import dev.hoori.api.core.service.ServiceException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Local owner-only JSON store for {@link CookieJar} backed by {@value #FILE}. */
public final class FileCookieJarService implements CookieJarService {

  public static final String FILE = "cookies.json";

  private static final int SCHEMA_VERSION = 1;
  private static final long MAX_SIZE = 4L << 20;

  private static final String COOKIES = "cookies";
  private static final String NAME = "name";
  private static final String VALUE = "value";
  private static final String DOMAIN = "domain";
  private static final String HOST_ONLY = "hostOnly";
  private static final String PATH = "path";
  private static final String SECURE = "secure";
  private static final String HTTP_ONLY = "httpOnly";
  private static final String EXPIRES_AT = "expiresAt";

  private final JsonFile store;
  private final Object lock = new Object();

  public FileCookieJarService(Path dataFolder) {
    this.store = new JsonFile(dataFolder, FILE, "cookies", MAX_SIZE);
  }

  @Override
  public CookieJar load() throws ServiceException {
    synchronized (lock) {
      ObjectNode root = store.readRoot(SCHEMA_VERSION);
      if (root == null) {
        return CookieJar.EMPTY;
      }
      ArrayNode array = store.requiredArray(root, COOKIES);
      var result = new ArrayList<CookieJarEntry>(array.size());
      for (JsonNode item : array) {
        if (!item.isObject()) {
          throw store.unreadable("cookie entry must be an object");
        }
        Instant expiresAt = null;
        JsonNode expNode = item.get(EXPIRES_AT);
        if (expNode != null && expNode.isString()) {
          try {
            expiresAt = Instant.parse(expNode.stringValue());
          } catch (DateTimeParseException _) {
            throw store.unreadable("invalid cookie expiration timestamp");
          }
        }
        result.add(new CookieJarEntry(
            store.requiredText(item, NAME),
            store.requiredText(item, VALUE),
            store.requiredText(item, DOMAIN),
            store.requiredBoolean(item, HOST_ONLY),
            store.requiredText(item, PATH),
            store.requiredBoolean(item, SECURE),
            store.requiredBoolean(item, HTTP_ONLY),
            expiresAt));
      }
      return new CookieJar(result);
    }
  }

  @Override
  public void save(CookieJar cookieJar) throws ServiceException {
    Objects.requireNonNull(cookieJar, "cookieJar");
    synchronized (lock) {
      ObjectNode root = JsonFile.newObject();
      ArrayNode array = JsonFile.newArray();
      for (var cookie : cookieJar.cookies()) {
        ObjectNode obj = JsonFile.newObject();
        obj.put(NAME, cookie.name());
        obj.put(VALUE, cookie.value());
        obj.put(DOMAIN, cookie.domain());
        obj.put(HOST_ONLY, cookie.hostOnly());
        obj.put(PATH, cookie.path());
        obj.put(SECURE, cookie.secure());
        obj.put(HTTP_ONLY, cookie.httpOnly());
        if (cookie.expiresAt() != null) {
          obj.put(EXPIRES_AT, cookie.expiresAt().toString());
        }
        array.add(obj);
      }
      root.set(COOKIES, array);
      store.writeRoot(SCHEMA_VERSION, root);
    }
  }

  @Override
  public void clear() throws ServiceException {
    synchronized (lock) {
      store.deleteIfExists();
    }
  }
}
