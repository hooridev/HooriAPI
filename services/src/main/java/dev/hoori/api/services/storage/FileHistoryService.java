package dev.hoori.api.services.storage;

import dev.hoori.api.core.model.HistoryEntry;
import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.service.HistoryService;
import dev.hoori.api.core.service.ServiceException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Local JSON file implementation of {@link HistoryService} backed by {@value #FILE}, retaining up
 * to {@value #MAX_ENTRIES} newest entries.
 */
public final class FileHistoryService implements HistoryService {

  public static final String FILE = "history.json";
  public static final int MAX_ENTRIES = 1_000;

  private static final int SCHEMA_VERSION = 1;
  private static final long MAX_SIZE = 8L << 20;

  private static final String ENTRIES = "entries";
  private static final String ID = "id";
  private static final String TIMESTAMP = "timestamp";
  private static final String METHOD = "method";
  private static final String URL = "url";
  private static final String STATUS_CODE = "statusCode";
  private static final String DURATION_MS = "durationMs";
  private static final String ERROR = "error";

  private final JsonFile store;
  private final Object lock = new Object();

  public FileHistoryService(Path dataFolder) {
    this.store = new JsonFile(dataFolder, FILE, "history", MAX_SIZE);
  }

  @Override
  public List<HistoryEntry> load() throws ServiceException {
    synchronized (lock) {
      return readLocked();
    }
  }

  @Override
  public void append(HistoryEntry entry) throws ServiceException {
    Objects.requireNonNull(entry, "entry");
    synchronized (lock) {
      var entries = new ArrayList<HistoryEntry>();
      entries.add(entry);
      for (var existing : readLocked()) {
        if (entries.size() >= MAX_ENTRIES) {
          break;
        }
        entries.add(existing);
      }
      writeLocked(entries);
    }
  }

  @Override
  public void clear() throws ServiceException {
    synchronized (lock) {
      store.deleteIfExists();
    }
  }

  private List<HistoryEntry> readLocked() throws ServiceException {
    ObjectNode root = store.readRoot(SCHEMA_VERSION);
    if (root == null) {
      return List.of();
    }
    ArrayNode array = store.requiredArray(root, ENTRIES);
    var result = new ArrayList<HistoryEntry>(array.size());
    for (JsonNode item : array) {
      if (!item.isObject()) {
        throw store.unreadable("history entry must be an object");
      }
      JsonNode errorNode = item.get(ERROR);
      String error = errorNode != null && errorNode.isString() ? errorNode.stringValue() : null;
      result.add(new HistoryEntry(
          parseUuid(store.requiredText(item, ID)),
          parseInstant(store.requiredText(item, TIMESTAMP)),
          parseMethod(store.requiredText(item, METHOD)),
          store.requiredText(item, URL),
          (int) store.requiredLong(item, STATUS_CODE),
          Duration.ofMillis(Math.max(0L, store.requiredLong(item, DURATION_MS))),
          error));
    }
    return List.copyOf(result);
  }

  private void writeLocked(List<HistoryEntry> entries) throws ServiceException {
    ObjectNode root = JsonFile.newObject();
    ArrayNode array = JsonFile.newArray();
    for (var entry : entries) {
      ObjectNode obj = JsonFile.newObject();
      obj.put(ID, entry.id().toString());
      obj.put(TIMESTAMP, entry.timestamp().toString());
      obj.put(METHOD, entry.method().name());
      obj.put(URL, entry.url());
      obj.put(STATUS_CODE, entry.statusCode());
      obj.put(DURATION_MS, entry.duration().toMillis());
      if (entry.error() != null) {
        obj.put(ERROR, entry.error());
      }
      array.add(obj);
    }
    root.set(ENTRIES, array);
    store.writeRoot(SCHEMA_VERSION, root);
  }

  private UUID parseUuid(String raw) throws ServiceException {
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException _) {
      throw store.unreadable("invalid UUID '" + raw + "'");
    }
  }

  private Instant parseInstant(String raw) throws ServiceException {
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException _) {
      throw store.unreadable("invalid timestamp '" + raw + "'");
    }
  }

  private HttpMethod parseMethod(String raw) throws ServiceException {
    try {
      return HttpMethod.valueOf(raw);
    } catch (IllegalArgumentException _) {
      throw store.unreadable("unknown HTTP method '" + raw + "'");
    }
  }
}
