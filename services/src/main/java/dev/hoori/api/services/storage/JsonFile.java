package dev.hoori.api.services.storage;

import dev.hoori.api.core.service.ServiceException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Objects;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Atomic, owner-only JSON file store shared by workspace, environment, and history services. Uses
 * Jackson's tree model with explicit field names so no reflection is needed and record refactors
 * cannot silently alter persisted schemas.
 */
final class JsonFile {

  private static final boolean POSIX =
      FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

  private static final FileAttribute<?>[] OWNER_DIR = POSIX
      ? new FileAttribute<?>[] {
        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
      }
      : new FileAttribute<?>[0];

  private static final FileAttribute<?>[] OWNER_FILE = POSIX
      ? new FileAttribute<?>[] {
        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
      }
      : new FileAttribute<?>[0];

  private static final Set<StandardOpenOption> WRITE_TEMP =
      Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);

  private static final String VERSION_FIELD = "version";

  // Lazy holder: keeps Jackson initialization off the UI thread during startup.
  private static final class MapperHolder {
    static final JsonMapper MAPPER = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(SerializationFeature.INDENT_OUTPUT)
        .build();

    private MapperHolder() {}
  }

  private final Path folder;
  private final Path file;
  private final String label;
  private final long maxSize;

  JsonFile(Path folder, String fileName, String label, long maxSize) {
    this.folder = Objects.requireNonNull(folder, "folder");
    this.file = folder.resolve(Objects.requireNonNull(fileName, "fileName"));
    this.label = Objects.requireNonNull(label, "label");
    this.maxSize = maxSize;
  }

  static ObjectNode newObject() {
    return MapperHolder.MAPPER.createObjectNode();
  }

  static ArrayNode newArray() {
    return MapperHolder.MAPPER.createArrayNode();
  }

  /** Reads and parses the root object for the expected schema version, or null if absent. */
  ObjectNode readRoot(int expectedVersion) throws ServiceException {
    byte[] bytes = readBytes();
    if (bytes == null) {
      return null;
    }
    JsonNode tree = parseTree(bytes);
    if (!tree.isObject()) {
      throw unreadable("root value must be a JSON object");
    }
    JsonNode versionNode = tree.get(VERSION_FIELD);
    if (versionNode == null || !versionNode.isIntegralNumber()) {
      throw unreadable("missing integer version field");
    }
    int version = versionNode.intValue();
    if (version != expectedVersion) {
      throw unreadable("unsupported version " + version + " (expected " + expectedVersion + ")");
    }
    return (ObjectNode) tree;
  }

  /** Serializes {@code root} with its schema version and replaces the target file atomically. */
  void writeRoot(int version, ObjectNode root) throws ServiceException {
    root.put(VERSION_FIELD, version);
    byte[] bytes;
    try {
      bytes = MapperHolder.MAPPER.writeValueAsBytes(root);
    } catch (JacksonException e) {
      throw new ServiceException("Could not serialize " + label + ".", e);
    }
    writeAtomically(bytes);
  }

  /** Deletes the target file if it exists. */
  void deleteIfExists() throws ServiceException {
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      throw new ServiceException("Could not clear " + label + " in " + file + ".", e);
    }
  }

  String requiredText(JsonNode parent, String field) throws ServiceException {
    JsonNode node = parent.get(field);
    if (node == null || !node.isString()) {
      throw unreadable("field '" + field + "' must be a string");
    }
    return node.stringValue();
  }

  boolean requiredBoolean(JsonNode parent, String field) throws ServiceException {
    JsonNode node = parent.get(field);
    if (node == null || !node.isBoolean()) {
      throw unreadable("field '" + field + "' must be a boolean");
    }
    return node.booleanValue();
  }

  long requiredLong(JsonNode parent, String field) throws ServiceException {
    JsonNode node = parent.get(field);
    if (node == null || !node.isIntegralNumber()) {
      throw unreadable("field '" + field + "' must be an integer");
    }
    return node.longValue();
  }

  ArrayNode requiredArray(JsonNode parent, String field) throws ServiceException {
    JsonNode node = parent.get(field);
    if (node == null || !node.isArray()) {
      throw unreadable("field '" + field + "' must be an array");
    }
    return (ArrayNode) node;
  }

  ServiceException unreadable(String reason) {
    return new ServiceException("Cannot read " + label + " in " + file + ": " + reason + ".");
  }

  private byte[] readBytes() throws ServiceException {
    try {
      if (Files.size(file) > maxSize) {
        throw unreadable("file exceeds " + (maxSize >> 20) + " MB limit");
      }
      return Files.readAllBytes(file);
    } catch (NoSuchFileException _) {
      return null;
    } catch (IOException e) {
      throw new ServiceException("Could not read " + label + " in " + file + ".", e);
    }
  }

  private JsonNode parseTree(byte[] bytes) throws ServiceException {
    try {
      return MapperHolder.MAPPER.readTree(bytes);
    } catch (JacksonException malformed) {
      // Never echo raw JSON text in errors, as files may hold API tokens or secrets.
      var location = malformed.getLocation();
      String reason = location == null
          ? "invalid JSON"
          : "invalid JSON at line " + location.getLineNr() + ", column " + location.getColumnNr();
      throw unreadable(reason);
    }
  }

  private void writeAtomically(byte[] bytes) throws ServiceException {
    Path temp = null;
    try {
      Files.createDirectories(folder, OWNER_DIR);
      temp = folder.resolve(file.getFileName() + "." + System.nanoTime() + ".tmp");
      try (var channel = FileChannel.open(temp, WRITE_TEMP, OWNER_FILE)) {
        var buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
          channel.write(buffer);
        }
        channel.force(true);
      }
      moveReplacing(temp, file);
    } catch (IOException e) {
      throw new ServiceException("Could not save " + label + " to " + file + ".", e);
    } finally {
      if (temp != null) {
        try {
          Files.deleteIfExists(temp);
        } catch (IOException _) {
          // Best-effort cleanup of the temporary file after a failure.
        }
      }
    }
  }

  private static void moveReplacing(Path source, Path target) throws IOException {
    try {
      Files.move(
          source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException _) {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }
}
