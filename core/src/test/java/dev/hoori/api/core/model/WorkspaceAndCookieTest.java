package dev.hoori.api.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkspaceAndCookieTest {

  @Test
  void workspaceMutationsAddRenameToggleAndDeleteEntries() {
    UUID folderId = UUID.randomUUID();
    var req = HttpRequestSpec.untitled().withName("Health").withUrl("http://localhost/health");

    Workspace ws =
        Workspace.EMPTY.withNewFolder(null, folderId, "Backend").withSavedRequest(folderId, req);
    assertEquals(1, ws.allRequests().size());
    assertEquals("Health", ws.findRequest(req.id()).orElseThrow().name());

    ws = ws.withSavedRequest(null, req.withUrl("http://localhost/ready"));
    assertEquals(
        "http://localhost/ready", ws.findRequest(req.id()).orElseThrow().url());

    ws = ws.withRenamedEntry(folderId, "Core API").withRenamedEntry(req.id(), "Readiness");
    var folder = (WorkspaceEntry.Folder) ws.entries().getFirst();
    assertEquals("Core API", folder.name());
    assertEquals("Readiness", ws.findRequest(req.id()).orElseThrow().name());

    ws = ws.withFolderOpen(folderId, false);
    assertFalse(((WorkspaceEntry.Folder) ws.entries().getFirst()).open());

    ws = ws.withDeletedEntry(req.id());
    assertTrue(ws.allRequests().isEmpty());
  }

  @Test
  void workspaceMovesEntriesBeforeAfterIntoAndPreventsCycles() {
    UUID parentId = UUID.randomUUID();
    UUID childFolderId = UUID.randomUUID();
    var reqA = HttpRequestSpec.untitled().withName("A").withUrl("http://localhost/a");
    var reqB = HttpRequestSpec.untitled().withName("B").withUrl("http://localhost/b");

    Workspace ws = Workspace.EMPTY
        .withNewFolder(null, parentId, "Parent")
        .withNewFolder(parentId, childFolderId, "Child")
        .withSavedRequest(null, reqA)
        .withSavedRequest(null, reqB);

    // Prevent illegal moves: self, into request, parent into own descendant.
    assertFalse(ws.canMove(parentId, parentId, Workspace.Place.BEFORE));
    assertFalse(ws.canMove(reqA.id(), reqB.id(), Workspace.Place.INTO));
    assertFalse(ws.canMove(parentId, childFolderId, Workspace.Place.INTO));
    assertFalse(ws.canMove(parentId, childFolderId, Workspace.Place.AFTER));

    // Reorder reqB before reqA.
    ws = ws.withMovedEntry(reqB.id(), reqA.id(), Workspace.Place.BEFORE);
    assertEquals(reqB.id(), ws.entries().get(1).id());
    assertEquals(reqA.id(), ws.entries().get(2).id());

    // Move reqA into Child folder (opening it if closed).
    ws = ws.withFolderOpen(childFolderId, false);
    ws = ws.withMovedEntry(reqA.id(), childFolderId, Workspace.Place.INTO);
    assertEquals(2, ws.entries().size());
    var childFolder = (WorkspaceEntry.Folder) ws.findEntry(childFolderId).orElseThrow();
    assertTrue(childFolder.open());
    assertEquals(1, childFolder.entries().size());
    assertEquals(reqA.id(), childFolder.entries().getFirst().id());

    // Duplicate reqA inside Child folder right after original.
    UUID dupId = UUID.randomUUID();
    ws = ws.withDuplicatedRequest(reqA.id(), dupId);
    var afterDup = (WorkspaceEntry.Folder) ws.findEntry(childFolderId).orElseThrow();
    assertEquals(2, afterDup.entries().size());
    assertEquals(reqA.id(), afterDup.entries().get(0).id());
    assertEquals(dupId, afterDup.entries().get(1).id());
    assertEquals("A (copy)", afterDup.entries().get(1).name());
  }

  @Test
  void parsesSetCookieHeadersFromResponse() {
    var response = new HttpResponseData(
        200,
        List.of(
            KeyValue.of("Content-Type", "application/json"),
            KeyValue.of(
                "Set-Cookie",
                "session=xyz123; Path=/; Domain=api.example.com; Max-Age=3600; HttpOnly; Secure;"
                    + " SameSite=Lax"),
            KeyValue.of("set-cookie", "theme=dark; Path=/app")),
        new byte[0],
        Duration.ofMillis(5),
        "https://api.example.com/login");

    var cookies = response.cookies();
    assertEquals(2, cookies.size());
    ResponseCookie first = cookies.getFirst();
    assertEquals("session", first.name());
    assertEquals("xyz123", first.value());
    assertEquals("api.example.com", first.domain());
    assertEquals("/", first.path());
    assertEquals("Max-Age=3600", first.expires());
    assertTrue(first.httpOnly());
    assertTrue(first.secure());
    assertEquals("Lax", first.sameSite());

    ResponseCookie second = cookies.get(1);
    assertEquals("theme", second.name());
    assertEquals("dark", second.value());
    assertFalse(second.httpOnly());
  }
}
