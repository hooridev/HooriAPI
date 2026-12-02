package dev.hoori.api.services.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.EnvironmentVariable;
import dev.hoori.api.core.model.HistoryEntry;
import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.secret.Keyring;
import dev.hoori.api.core.secret.SecretStore;
import dev.hoori.api.core.service.ServiceException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileEnvironmentAndHistoryServiceTest {

  private static final class MapSecretStore implements SecretStore {
    final Map<UUID, String> values = new HashMap<>();

    @Override
    public void store(UUID key, char[] secret) {
      values.put(key, new String(secret));
    }

    @Override
    public Optional<char[]> read(UUID key) {
      String value = values.get(key);
      return value == null ? Optional.empty() : Optional.of(value.toCharArray());
    }

    @Override
    public void delete(UUID key) {
      values.remove(key);
    }
  }

  @Test
  void storesPlainVariablesInJsonAndSecretsOnlyInKeyring(@TempDir Path temp)
      throws ServiceException, IOException {
    var secrets = new MapSecretStore();
    var service = new FileEnvironmentService(temp, () -> new Keyring.Available(secrets));
    assertTrue(service.load().isEmpty());

    String secretValue = "sk_live_never_on_disk_987654";
    var baseUrl = EnvironmentVariable.plain("baseUrl", "http://127.0.0.1:8080");
    var apiKey = EnvironmentVariable.secret("apiKey", secretValue);
    var env = new Environment(UUID.randomUUID(), "Production", List.of(baseUrl, apiKey));

    service.save(List.of(env));

    // Secret must never appear in environments.json on disk.
    String rawJson = Files.readString(temp.resolve(FileEnvironmentService.FILE));
    assertFalse(rawJson.contains(secretValue), rawJson);
    assertEquals(secretValue, secrets.values.get(apiKey.id()));

    // Reloading hydrates the secret from the keyring.
    assertEquals(List.of(env), service.load());

    // Removing the secret variable deletes it from the keyring too.
    service.save(List.of(env.withVariables(List.of(baseUrl))));
    assertFalse(secrets.values.containsKey(apiKey.id()));
  }

  @Test
  void unavailableKeyringNeverWritesSecretsToDiskAndReportsError(@TempDir Path temp)
      throws IOException {
    Keyring unavailable = new Keyring.Unavailable(Keyring.Reason.NO_SERVICE, "no daemon in test");
    var service = new FileEnvironmentService(temp, () -> unavailable);
    String secretValue = "top-secret-token";
    var env = new Environment(
        UUID.randomUUID(), "Staging", List.of(EnvironmentVariable.secret("token", secretValue)));

    assertThrows(ServiceException.class, () -> service.save(List.of(env)));
    String rawJson = Files.readString(temp.resolve(FileEnvironmentService.FILE));
    assertFalse(rawJson.contains(secretValue), rawJson);
  }

  @Test
  void appendsNewestFirstAndClearsHistory(@TempDir Path temp) throws ServiceException {
    var service = new FileHistoryService(temp);
    assertTrue(service.load().isEmpty());

    var first = new HistoryEntry(
        UUID.randomUUID(),
        Instant.parse("2026-12-02T10:00:00Z"),
        HttpMethod.GET,
        "http://127.0.0.1/first",
        200,
        Duration.ofMillis(42),
        null);
    var second = new HistoryEntry(
        UUID.randomUUID(),
        Instant.parse("2026-12-02T10:01:00Z"),
        HttpMethod.POST,
        "http://127.0.0.1/second",
        0,
        Duration.ofMillis(10),
        "Connection refused");

    service.append(first);
    service.append(second);
    assertEquals(List.of(second, first), service.load());

    service.clear();
    assertTrue(service.load().isEmpty());
  }
}
