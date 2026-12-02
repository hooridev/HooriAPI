package dev.hoori.api.core.service;

import dev.hoori.api.core.model.WorkspaceEntry;
import java.nio.file.Path;

/**
 * Imports OpenAPI 3.x or Swagger 2.0 specifications (JSON or YAML) into a workspace {@link
 * WorkspaceEntry.Folder} of ready-to-run HTTP requests.
 */
public interface OpenApiImportService {

  /**
   * Parses an OpenAPI specification from text (JSON or YAML).
   *
   * @param content raw OpenAPI JSON or YAML document
   * @param fallbackName folder name used if {@code info.title} is absent
   * @return imported folder containing requests (grouped by tags when present)
   */
  WorkspaceEntry.Folder importSpec(String content, String fallbackName) throws ServiceException;

  /** Reads and parses an OpenAPI JSON or YAML file from disk. */
  WorkspaceEntry.Folder importFile(Path file) throws ServiceException;
}
