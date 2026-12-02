package dev.hoori.api.services.storage;

import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.SessionState;
import dev.hoori.api.core.model.UpdateChannel;
import dev.hoori.api.core.service.ServiceException;
import dev.hoori.api.core.service.SessionService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Local JSON store for persistent UI {@link SessionState} backed by {@value #FILE}. */
public final class FileSessionService implements SessionService {

  public static final String FILE = "session.json";

  private static final int SCHEMA_VERSION = 1;
  private static final long MAX_SIZE = 8L << 20;

  private static final String OPEN_REQUESTS = "openRequests";
  private static final String ACTIVE_TAB_INDEX = "activeTabIndex";
  private static final String ACTIVE_ENVIRONMENT_ID = "activeEnvironmentId";
  private static final String DARK_THEME = "darkTheme";
  private static final String COOKIES_ENABLED = "cookiesEnabled";
  private static final String UPDATE_CHANNEL = "updateChannel";

  private final JsonFile store;
  private final Object lock = new Object();

  public FileSessionService(Path configFolder) {
    this.store = new JsonFile(configFolder, FILE, "session", MAX_SIZE);
  }

  @Override
  public SessionState load() throws ServiceException {
    synchronized (lock) {
      ObjectNode root = store.readRoot(SCHEMA_VERSION);
      if (root == null) {
        return SessionState.DEFAULT;
      }
      ArrayNode reqArray = store.requiredArray(root, OPEN_REQUESTS);
      var openRequests = new ArrayList<HttpRequestSpec>(reqArray.size());
      for (JsonNode item : reqArray) {
        if (!item.isObject()) {
          throw store.unreadable("open request entry must be an object");
        }
        openRequests.add(RequestJsonCodec.readRequest(store, item));
      }
      int activeTabIndex = (int) store.requiredLong(root, ACTIVE_TAB_INDEX);
      UUID activeEnvId = null;
      JsonNode envNode = root.get(ACTIVE_ENVIRONMENT_ID);
      if (envNode != null && envNode.isString()) {
        activeEnvId = RequestJsonCodec.parseUuid(store, envNode.stringValue());
      }
      boolean darkTheme = store.requiredBoolean(root, DARK_THEME);
      boolean cookiesEnabled = store.requiredBoolean(root, COOKIES_ENABLED);
      UpdateChannel channel = parseChannel(store.requiredText(root, UPDATE_CHANNEL));
      return new SessionState(
          openRequests, activeTabIndex, activeEnvId, darkTheme, cookiesEnabled, channel);
    }
  }

  @Override
  public void save(SessionState session) throws ServiceException {
    Objects.requireNonNull(session, "session");
    synchronized (lock) {
      ObjectNode root = JsonFile.newObject();
      ArrayNode reqArray = JsonFile.newArray();
      for (var request : session.openRequests()) {
        reqArray.add(RequestJsonCodec.writeRequest(request));
      }
      root.set(OPEN_REQUESTS, reqArray);
      root.put(ACTIVE_TAB_INDEX, session.activeTabIndex());
      if (session.activeEnvironmentId() != null) {
        root.put(ACTIVE_ENVIRONMENT_ID, session.activeEnvironmentId().toString());
      }
      root.put(DARK_THEME, session.darkTheme());
      root.put(COOKIES_ENABLED, session.cookiesEnabled());
      root.put(UPDATE_CHANNEL, session.updateChannel().name());
      store.writeRoot(SCHEMA_VERSION, root);
    }
  }

  private UpdateChannel parseChannel(String raw) throws ServiceException {
    try {
      return UpdateChannel.valueOf(raw);
    } catch (IllegalArgumentException _) {
      throw store.unreadable("unknown update channel '" + raw + "'");
    }
  }
}
