package dev.hoori.api.services.secret;

import static java.lang.foreign.MemoryLayout.PathElement.groupElement;
import static java.lang.foreign.MemoryLayout.paddingLayout;
import static java.lang.foreign.MemoryLayout.sequenceLayout;
import static java.lang.foreign.MemoryLayout.structLayout;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;

import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.secret.Keyring.Available;
import dev.hoori.api.core.secret.Keyring.Reason;
import dev.hoori.api.core.secret.Keyring.Unavailable;
import dev.hoori.api.core.secret.SecretStore;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

/** Stores secrets in the Linux desktop Secret Service via {@code libsecret-1.so.0} and FFM. */
final class LinuxSecretService implements SecretStore {

  static final String LIBRARY = "libsecret-1.so.0";
  static final String SCHEMA_NAME = "dev.hoori.api.Secret";
  static final String ATTRIBUTE = "key";

  /** C {@code SecretSchema} layout on x64. */
  static final StructLayout SCHEMA_LAYOUT = structLayout(
      ADDRESS.withName("name"),
      JAVA_INT.withName("flags"),
      paddingLayout(4),
      sequenceLayout(
              32,
              structLayout(ADDRESS.withName("name"), JAVA_INT.withName("type"), paddingLayout(4)))
          .withName("attributes"),
      JAVA_INT.withName("reserved"),
      paddingLayout(4),
      sequenceLayout(7, ADDRESS).withName("reserved1to7"));

  private static final int SECRET_SERVICE_OPEN_SESSION = 1 << 1;
  private static final int SECRET_SEARCH_NONE = 0;
  private static final long ERROR_CODE = 4;
  private static final long ERROR_MESSAGE = 8;

  private final MemorySegment schema;
  private final MethodHandle serviceGet;
  private final MemorySegment objectUnrefSymbol;
  private final MethodHandle objectUnref;
  private final MethodHandle listFreeFull;
  private final MethodHandle errorFree;
  private final MethodHandle storeSync;
  private final MethodHandle lookupSync;
  private final MethodHandle clearSync;
  private final MethodHandle searchSync;
  private final MethodHandle passwordFree;

  @SuppressWarnings("restricted") // accesses libsecret through Java's FFM API
  static Keyring open(String library) {
    LinuxSecretService service;
    try {
      service = new LinuxSecretService(SymbolLookup.libraryLookup(library, Arena.global()));
    } catch (IllegalArgumentException | NoSuchElementException e) {
      return new Unavailable(
          Reason.LIBRARY_NOT_FOUND, e.getMessage() == null ? library : e.getMessage());
    }
    try {
      service.connect();
    } catch (IOException e) {
      return new Unavailable(
          Reason.NO_SERVICE,
          e.getMessage() == null ? "Secret Service unavailable" : e.getMessage());
    }
    return new Available(service);
  }

  @SuppressWarnings("restricted") // accesses libsecret through Java's FFM API
  private LinuxSecretService(SymbolLookup lib) {
    Linker linker = Linker.nativeLinker();
    serviceGet = linker.downcallHandle(
        lib.findOrThrow("secret_service_get_sync"),
        FunctionDescriptor.of(ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    objectUnrefSymbol = lib.findOrThrow("g_object_unref");
    objectUnref = linker.downcallHandle(objectUnrefSymbol, FunctionDescriptor.ofVoid(ADDRESS));
    listFreeFull = linker.downcallHandle(
        lib.findOrThrow("g_list_free_full"), FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    errorFree =
        linker.downcallHandle(lib.findOrThrow("g_error_free"), FunctionDescriptor.ofVoid(ADDRESS));
    storeSync = linker.downcallHandle(
        lib.findOrThrow("secret_password_store_sync"),
        FunctionDescriptor.of(
            JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS,
            ADDRESS),
        Linker.Option.firstVariadicArg(6));
    lookupSync = linker.downcallHandle(
        lib.findOrThrow("secret_password_lookup_sync"),
        FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
        Linker.Option.firstVariadicArg(3));
    clearSync = linker.downcallHandle(
        lib.findOrThrow("secret_password_clear_sync"),
        FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
        Linker.Option.firstVariadicArg(3));
    searchSync = linker.downcallHandle(
        lib.findOrThrow("secret_password_search_sync"),
        FunctionDescriptor.of(
            ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
        Linker.Option.firstVariadicArg(4));
    passwordFree = linker.downcallHandle(
        lib.findOrThrow("secret_password_free"), FunctionDescriptor.ofVoid(ADDRESS));

    Arena arena = Arena.ofAuto();
    schema = arena.allocate(SCHEMA_LAYOUT);
    schema.set(ADDRESS, 0, arena.allocateFrom(SCHEMA_NAME));
    schema.set(
        ADDRESS,
        SCHEMA_LAYOUT.byteOffset(groupElement("attributes")),
        arena.allocateFrom(ATTRIBUTE));
  }

  @Override
  public void store(UUID key, char[] secret) throws IOException {
    try (Arena call = Arena.ofConfined()) {
      MemorySegment password = utf8(secret, call);
      try {
        MemorySegment error = call.allocate(ADDRESS);
        int stored = (int) call(
            storeSync,
            schema,
            MemorySegment.NULL,
            call.allocateFrom(label(key)),
            password,
            MemorySegment.NULL,
            error,
            call.allocateFrom(ATTRIBUTE),
            call.allocateFrom(key.toString()),
            MemorySegment.NULL);
        check(error);
        if (stored == 0) {
          throw new IOException(
              "Secret Service did not store the secret; the keyring may be locked.");
        }
      } finally {
        password.fill((byte) 0);
      }
    }
  }

  @Override
  public Optional<char[]> read(UUID key) throws IOException {
    try (Arena call = Arena.ofConfined()) {
      MemorySegment error = call.allocate(ADDRESS);
      MemorySegment password = (MemorySegment) call(
          lookupSync,
          schema,
          MemorySegment.NULL,
          error,
          call.allocateFrom(ATTRIBUTE),
          call.allocateFrom(key.toString()),
          MemorySegment.NULL);
      check(error);
      if (password.equals(MemorySegment.NULL)) {
        throwIfFound(key, "The keyring is locked; the secret cannot be read.");
        return Optional.empty();
      }
      MemorySegment bytes = cString(password);
      try {
        return Optional.of(fromUtf8(bytes));
      } finally {
        bytes.fill((byte) 0);
        call(passwordFree, password);
      }
    }
  }

  @Override
  public void delete(UUID key) throws IOException {
    try (Arena call = Arena.ofConfined()) {
      MemorySegment error = call.allocate(ADDRESS);
      call(
          clearSync,
          schema,
          MemorySegment.NULL,
          error,
          call.allocateFrom(ATTRIBUTE),
          call.allocateFrom(key.toString()),
          MemorySegment.NULL);
      check(error);
    }
    throwIfFound(key, "The keyring is locked; the secret is still stored.");
  }

  private void throwIfFound(UUID key, String message) throws IOException {
    try (Arena call = Arena.ofConfined()) {
      MemorySegment error = call.allocate(ADDRESS);
      MemorySegment items = (MemorySegment) call(
          searchSync,
          schema,
          SECRET_SEARCH_NONE,
          MemorySegment.NULL,
          error,
          call.allocateFrom(ATTRIBUTE),
          call.allocateFrom(key.toString()),
          MemorySegment.NULL);
      check(error);
      if (!items.equals(MemorySegment.NULL)) {
        call(listFreeFull, items, objectUnrefSymbol);
        throw new IOException(message);
      }
    }
  }

  private void connect() throws IOException {
    try (Arena call = Arena.ofConfined()) {
      MemorySegment error = call.allocate(ADDRESS);
      MemorySegment service =
          (MemorySegment) call(serviceGet, SECRET_SERVICE_OPEN_SESSION, MemorySegment.NULL, error);
      check(error);
      call(objectUnref, service);
    }
  }

  @SuppressWarnings("restricted") // reinterprets native GError pointer
  private void check(MemorySegment error) throws IOException {
    MemorySegment gerror = error.get(ADDRESS, 0);
    if (gerror.equals(MemorySegment.NULL)) {
      return;
    }
    gerror = gerror.reinterpret(16);
    String message =
        gerror.get(ADDRESS, ERROR_MESSAGE).reinterpret(Long.MAX_VALUE).getString(0);
    int code = gerror.get(JAVA_INT, ERROR_CODE);
    call(errorFree, gerror);
    throw new IOException("Secret Service: " + message + " (code " + code + ")");
  }

  static String label(UUID key) {
    return "HooriAPI " + key;
  }

  static MemorySegment utf8(char[] secret, Arena arena) {
    for (char c : secret) {
      if (c == 0) {
        throw new IllegalArgumentException("A secret cannot hold a NUL character.");
      }
    }
    MemorySegment out = arena.allocate(secret.length * 3L + 1);
    CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder();
    var bytes = out.asByteBuffer();
    CoderResult result = encoder.encode(CharBuffer.wrap(secret), bytes, true);
    if (result.isUnderflow()) {
      result = encoder.flush(bytes);
    }
    if (result.isError()) {
      out.fill((byte) 0);
      throw new IllegalArgumentException("A secret must not hold an unpaired surrogate.");
    }
    return out;
  }

  @SuppressWarnings("restricted") // walks null-terminated C string from libsecret
  static MemorySegment cString(MemorySegment pointer) {
    MemorySegment all = pointer.reinterpret(Long.MAX_VALUE);
    long length = 0;
    while (all.get(JAVA_BYTE, length) != 0) {
      length++;
    }
    return pointer.reinterpret(length);
  }

  static char[] fromUtf8(MemorySegment bytes) throws IOException {
    char[] buffer = new char[Math.toIntExact(bytes.byteSize())];
    CharBuffer chars = CharBuffer.wrap(buffer);
    try {
      if (StandardCharsets.UTF_8
          .newDecoder()
          .decode(bytes.asByteBuffer(), chars, true)
          .isError()) {
        throw new IOException("The stored secret is not valid UTF-8.");
      }
      return Arrays.copyOf(buffer, chars.position());
    } finally {
      Arrays.fill(buffer, '\0');
    }
  }

  private static Object call(MethodHandle handle, Object... arguments) {
    try {
      return handle.invokeWithArguments(arguments);
    } catch (RuntimeException | Error e) {
      throw e;
    } catch (Throwable e) {
      throw new AssertionError(e);
    }
  }
}
