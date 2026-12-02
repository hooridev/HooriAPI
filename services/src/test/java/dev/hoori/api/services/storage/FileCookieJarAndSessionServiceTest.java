package dev.hoori.api.services.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.hoori.api.core.model.CookieJar;
import dev.hoori.api.core.model.CookieJarEntry;
import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.SessionState;
import dev.hoori.api.core.model.UpdateChannel;
import dev.hoori.api.core.service.ServiceException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileCookieJarAndSessionServiceTest {

  @Test
  void savesLoadsAndClearsCookieJar(@TempDir Path temp) throws ServiceException {
    var service = new FileCookieJarService(temp);
    assertEquals(CookieJar.EMPTY, service.load());

    var jar = new CookieJar(List.of(
        new CookieJarEntry(
            "sid",
            "xyz",
            "example.com",
            false,
            "/",
            true,
            true,
            Instant.parse("2027-01-01T00:00:00Z")),
        new CookieJarEntry("pref", "dark", "localhost", true, "/app", false, false, null)));
    service.save(jar);
    assertEquals(jar, service.load());

    service.clear();
    assertTrue(service.load().cookies().isEmpty());
  }

  @Test
  void savesAndRestoresSessionState(@TempDir Path temp) throws ServiceException {
    var service = new FileSessionService(temp);
    assertEquals(SessionState.DEFAULT, service.load());

    var req = HttpRequestSpec.untitled()
        .withName("Orders")
        .withMethod(HttpMethod.POST)
        .withUrl("https://api.example.com/orders")
        .withAuth(new RequestAuth.Bearer("{{token}}"));
    var session =
        new SessionState(List.of(req), 0, UUID.randomUUID(), false, false, UpdateChannel.NIGHTLY);
    service.save(session);
    assertEquals(session, service.load());
  }
}
