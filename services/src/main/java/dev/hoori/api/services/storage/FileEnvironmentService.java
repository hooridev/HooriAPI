package dev.hoori.api.services.storage;

import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.EnvironmentVariable;
import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.secret.SecretStore;
import dev.hoori.api.core.service.EnvironmentService;
import dev.hoori.api.core.service.ServiceException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Local JSON file implementation of {@link EnvironmentService} backed by {@value #FILE}. Plain
 * variables are stored in JSON; secret variables store only their metadata in JSON while their
 * values live exclusively in the OS {@link Keyring}.
 */
public final class FileEnvironmentService implements EnvironmentService {

  public static final String FILE = "environments.json";

  private static final int SCHEMA_VERSION = 1;
  private static final long MAX_SIZE = 4L << 20;

  private static final String ENVIRONMENTS = "environments";
  private static final String ID = "id";
  private static final String NAME = "name";
  private static final String VARIABLES = "variables";
  private static final String VALUE = "value";
  private static final String ENABLED = "enabled";
  private static final String SECRET = "secret";

  private final JsonFile store;
  private final Supplier<Keyring> keyringSupplier;
  private final Object lock = new Object();

  public FileEnvironmentService(Path configFolder, Supplier<Keyring> keyringSupplier) {
    this.store = new JsonFile(configFolder, FILE, "environments", MAX_SIZE);
    this.keyringSupplier = Objects.requireNonNull(keyringSupplier, "keyringSupplier");
  }

  @Override
  public List<Environment> load() throws ServiceException {
    synchronized (lock) {
      ObjectNode root = store.readRoot(SCHEMA_VERSION);
      if (root == null) {
        return List.of();
      }
      List<Environment> raw = readEnvironments(root);
      if (!containsSecrets(raw)) {
        return raw;
      }
      Keyring keyring = keyringSupplier.get();
      if (!(keyring instanceof Keyring.Available available)) {
        return raw;
      }
      return hydrateSecrets(raw, available.store());
    }
  }

  @Override
  public void save(List<Environment> environments) throws ServiceException {
    Objects.requireNonNull(environments, "environments");
    synchronized (lock) {
      Set<UUID> previousSecrets = readExistingSecretIds();
      Set<UUID> currentSecrets = collectSecretIds(environments);
      boolean hasNonEmptySecrets = hasNonEmptySecretValues(environments);

      // Persist JSON metadata first; secret values are never written to disk.
      writeEnvironments(environments);

      if (previousSecrets.isEmpty() && currentSecrets.isEmpty()) {
        return;
      }

      Keyring keyring = keyringSupplier.get();
      switch (keyring) {
        case Keyring.Available available ->
          syncSecrets(environments, previousSecrets, currentSecrets, available.store());
        case Keyring.Unavailable unavailable -> {
          if (hasNonEmptySecrets) {
            throw new ServiceException(
                "Saved environment metadata, but secret values could not be stored because the OS"
                    + " keyring is unavailable ("
                    + unavailable.detail()
                    + ").");
          }
        }
      }
    }
  }

  private List<Environment> readEnvironments(ObjectNode root) throws ServiceException {
    ArrayNode array = store.requiredArray(root, ENVIRONMENTS);
    var result = new ArrayList<Environment>(array.size());
    for (JsonNode item : array) {
      if (!item.isObject()) {
        throw store.unreadable("environment entry must be an object");
      }
      result.add(new Environment(
          parseUuid(store.requiredText(item, ID)),
          store.requiredText(item, NAME),
          readVariables(store.requiredArray(item, VARIABLES))));
    }
    return List.copyOf(result);
  }

  private List<EnvironmentVariable> readVariables(ArrayNode array) throws ServiceException {
    var list = new ArrayList<EnvironmentVariable>(array.size());
    for (JsonNode item : array) {
      if (!item.isObject()) {
        throw store.unreadable("variable entry must be an object");
      }
      UUID id = parseUuid(store.requiredText(item, ID));
      String name = store.requiredText(item, NAME);
      boolean enabled = store.requiredBoolean(item, ENABLED);
      boolean secret = store.requiredBoolean(item, SECRET);
      String value = secret ? "" : store.requiredText(item, VALUE);
      list.add(new EnvironmentVariable(id, name, value, enabled, secret));
    }
    return List.copyOf(list);
  }

  private void writeEnvironments(List<Environment> environments) throws ServiceException {
    ObjectNode root = JsonFile.newObject();
    ArrayNode array = JsonFile.newArray();
    for (var env : environments) {
      ObjectNode obj = JsonFile.newObject();
      obj.put(ID, env.id().toString());
      obj.put(NAME, env.name());
      obj.set(VARIABLES, writeVariables(env.variables()));
      array.add(obj);
    }
    root.set(ENVIRONMENTS, array);
    store.writeRoot(SCHEMA_VERSION, root);
  }

  private ArrayNode writeVariables(List<EnvironmentVariable> variables) {
    ArrayNode array = JsonFile.newArray();
    for (var variable : variables) {
      ObjectNode obj = JsonFile.newObject();
      obj.put(ID, variable.id().toString());
      obj.put(NAME, variable.name());
      obj.put(ENABLED, variable.enabled());
      obj.put(SECRET, variable.secret());
      if (!variable.secret()) {
        obj.put(VALUE, variable.value());
      }
      array.add(obj);
    }
    return array;
  }

  private List<Environment> hydrateSecrets(List<Environment> environments, SecretStore secrets)
      throws ServiceException {
    var hydrated = new ArrayList<Environment>(environments.size());
    for (var env : environments) {
      var vars = new ArrayList<EnvironmentVariable>(env.variables().size());
      for (var variable : env.variables()) {
        if (!variable.secret()) {
          vars.add(variable);
          continue;
        }
        String resolvedValue = readSecret(secrets, variable.id());
        vars.add(variable.withValue(resolvedValue));
      }
      hydrated.add(env.withVariables(vars));
    }
    return List.copyOf(hydrated);
  }

  private void syncSecrets(
      List<Environment> environments,
      Set<UUID> previousSecrets,
      Set<UUID> currentSecrets,
      SecretStore secrets)
      throws ServiceException {
    for (var env : environments) {
      for (var variable : env.variables()) {
        if (!variable.secret()) {
          continue;
        }
        writeSecret(secrets, variable.id(), variable.value());
      }
    }
    for (UUID removed : previousSecrets) {
      if (!currentSecrets.contains(removed)) {
        deleteSecret(secrets, removed);
      }
    }
  }

  private Set<UUID> readExistingSecretIds() {
    try {
      ObjectNode root = store.readRoot(SCHEMA_VERSION);
      if (root == null) {
        return Set.of();
      }
      return collectSecretIds(readEnvironments(root));
    } catch (ServiceException _) {
      return Set.of();
    }
  }

  private static Set<UUID> collectSecretIds(List<Environment> environments) {
    var ids = new HashSet<UUID>();
    for (var env : environments) {
      for (var variable : env.variables()) {
        if (variable.secret()) {
          ids.add(variable.id());
        }
      }
    }
    return ids;
  }

  private static boolean containsSecrets(List<Environment> environments) {
    for (var env : environments) {
      for (var variable : env.variables()) {
        if (variable.secret()) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean hasNonEmptySecretValues(List<Environment> environments) {
    for (var env : environments) {
      for (var variable : env.variables()) {
        if (variable.secret() && !variable.value().isEmpty()) {
          return true;
        }
      }
    }
    return false;
  }

  private static String readSecret(SecretStore secrets, UUID id) throws ServiceException {
    try {
      Optional<char[]> raw = secrets.read(id);
      if (raw.isEmpty()) {
        return "";
      }
      char[] chars = raw.get();
      try {
        return new String(chars);
      } finally {
        Arrays.fill(chars, '\0');
      }
    } catch (IOException e) {
      throw new ServiceException("Could not read secret from OS keyring: " + e.getMessage(), e);
    }
  }

  private static void writeSecret(SecretStore secrets, UUID id, String value)
      throws ServiceException {
    if (value.isEmpty()) {
      deleteSecret(secrets, id);
      return;
    }
    char[] chars = value.toCharArray();
    try {
      secrets.store(id, chars);
    } catch (IOException e) {
      throw new ServiceException("Could not store secret in OS keyring: " + e.getMessage(), e);
    } finally {
      Arrays.fill(chars, '\0');
    }
  }

  private static void deleteSecret(SecretStore secrets, UUID id) throws ServiceException {
    try {
      secrets.delete(id);
    } catch (IOException e) {
      throw new ServiceException("Could not delete secret from OS keyring: " + e.getMessage(), e);
    }
  }

  private UUID parseUuid(String raw) throws ServiceException {
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException _) {
      throw store.unreadable("invalid UUID '" + raw + "'");
    }
  }
}
