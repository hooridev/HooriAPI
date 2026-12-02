package dev.hoori.api.services.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import dev.hoori.api.core.model.Workspace;
import dev.hoori.api.core.model.WorkspaceEntry;
import dev.hoori.api.core.service.ServiceException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileWorkspaceServiceTest {

  @Test
  void returnsEmptyWorkspaceWhenFileDoesNotExist(@TempDir Path temp) throws ServiceException {
    var service = new FileWorkspaceService(temp);
    assertEquals(Workspace.EMPTY, service.load());
  }

  @Test
  void savesAndLoadsNestedFoldersAuthAndBodyTypes(@TempDir Path temp) throws ServiceException {
    var service = new FileWorkspaceService(temp);
    var bearerJson = new HttpRequestSpec(
        UUID.randomUUID(),
        "Create User",
        HttpMethod.POST,
        "{{baseUrl}}/users",
        List.of(KeyValue.of("limit", "25"), new KeyValue("debug", "1", false)),
        List.of(KeyValue.of("Accept", "application/json")),
        new RequestAuth.Bearer("{{token}}"),
        new RequestBody.Json("{\"name\":\"Ada\"}"),
        Duration.ofSeconds(15));
    var basicForm = new HttpRequestSpec(
        UUID.randomUUID(),
        "Submit Form",
        HttpMethod.POST,
        "{{baseUrl}}/login",
        List.of(),
        List.of(),
        new RequestAuth.Basic("alice", "{{pass}}"),
        new RequestBody.FormUrlEncoded(List.of(KeyValue.of("grant_type", "client_credentials"))),
        Duration.ofSeconds(30));
    var apiKeyRaw = new HttpRequestSpec(
        UUID.randomUUID(),
        "Send XML",
        HttpMethod.PUT,
        "{{baseUrl}}/xml",
        List.of(),
        List.of(),
        new RequestAuth.ApiKey("X-API-Key", "{{key}}", RequestAuth.ApiKeyLocation.HEADER),
        new RequestBody.Raw("application/xml", "<ok/>"),
        Duration.ofSeconds(20));

    var workspace = new Workspace(List.of(new WorkspaceEntry.Folder(
        UUID.randomUUID(),
        "Users API",
        true,
        List.of(
            new WorkspaceEntry.SavedRequest(bearerJson),
            new WorkspaceEntry.SavedRequest(basicForm),
            new WorkspaceEntry.SavedRequest(apiKeyRaw)))));

    service.save(workspace);
    assertEquals(workspace, service.load());
  }

  @Test
  void invalidJsonErrorDoesNotEchoFileContents(@TempDir Path temp) throws IOException {
    String secret = "super-secret-bearer-token-999";
    Files.writeString(temp.resolve(FileWorkspaceService.FILE), "{\"token\":\"" + secret);
    var service = new FileWorkspaceService(temp);

    ServiceException thrown = assertThrows(ServiceException.class, service::load);
    assertFalse(thrown.getMessage().contains(secret), thrown.getMessage());
  }
}
