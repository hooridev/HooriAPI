package dev.hoori.api.services.openapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import dev.hoori.api.core.model.Workspace;
import dev.hoori.api.core.model.WorkspaceEntry;
import dev.hoori.api.core.service.ServiceException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JacksonOpenApiImportServiceTest {

  private final JacksonOpenApiImportService importer = new JacksonOpenApiImportService();

  @Test
  void importsOpenApi3JsonWithTagsRefsAuthAndBodies() throws ServiceException {
    String spec = """
        {
          "openapi": "3.0.3",
          "info": { "title": "Pet Store" },
          "servers": [{ "url": "https://pets.example.com/v1" }],
          "components": {
            "securitySchemes": {
              "bearerAuth": { "type": "http", "scheme": "bearer" }
            },
            "schemas": {
              "NewPet": {
                "type": "object",
                "properties": {
                  "name": { "type": "string", "example": "Bello" },
                  "age": { "type": "integer", "example": 3 }
                }
              }
            }
          },
          "security": [{ "bearerAuth": [] }],
          "paths": {
            "/pets/{id}": {
              "get": {
                "tags": ["Pets"],
                "summary": "Get Pet",
                "parameters": [
                  { "name": "expand", "in": "query", "required": true, "example": "owner" }
                ]
              }
            },
            "/pets": {
              "post": {
                "tags": ["Pets"],
                "summary": "Create Pet",
                "requestBody": {
                  "content": {
                    "application/json": {
                      "schema": { "$ref": "#/components/schemas/NewPet" }
                    }
                  }
                }
              }
            }
          }
        }
        """;

    WorkspaceEntry.Folder folder = importer.importSpec(spec, "Fallback");
    assertEquals("Pet Store", folder.name());
    assertEquals(1, folder.entries().size());
    var petsTag = assertInstanceOf(WorkspaceEntry.Folder.class, folder.entries().getFirst());
    assertEquals("Pets", petsTag.name());

    var requests = new Workspace(List.of(folder)).allRequests();
    assertEquals(2, requests.size());

    var getPet = requests.getFirst();
    assertEquals(HttpMethod.GET, getPet.method());
    assertEquals("https://pets.example.com/v1/pets/{{id}}", getPet.url());
    assertEquals(new RequestAuth.Bearer("{{token}}"), getPet.auth());
    assertEquals(1, getPet.queryParams().size());
    assertEquals("expand", getPet.queryParams().getFirst().name());
    assertEquals("owner", getPet.queryParams().getFirst().value());
    assertTrue(getPet.queryParams().getFirst().enabled());

    var createPet = requests.get(1);
    assertEquals(HttpMethod.POST, createPet.method());
    var jsonBody = assertInstanceOf(RequestBody.Json.class, createPet.body());
    assertTrue(
        jsonBody.content().contains("\"name\" : \"Bello\"")
            || jsonBody.content().contains("\"name\": \"Bello\""),
        jsonBody.content());
  }

  @Test
  void importsOpenApi3YamlFromFile(@TempDir Path temp) throws IOException, ServiceException {
    String yaml = """
        openapi: 3.1.0
        info:
          title: Billing YAML API
        servers:
          - url: https://billing.example.com
        paths:
          /invoices:
            get:
              summary: List Invoices
        """;
    Path file = temp.resolve("billing.yaml");
    Files.writeString(file, yaml);

    WorkspaceEntry.Folder folder = importer.importFile(file);
    assertEquals("Billing YAML API", folder.name());
    var requests = new Workspace(List.of(folder)).allRequests();
    assertEquals(1, requests.size());
    assertEquals("https://billing.example.com/invoices", requests.getFirst().url());
  }

  @Test
  void rejectsInvalidOrNonOpenApiDocuments() {
    assertThrows(ServiceException.class, () -> importer.importSpec("{}", "Empty"));
    assertThrows(ServiceException.class, () -> importer.importSpec("   ", "Blank"));
  }
}
