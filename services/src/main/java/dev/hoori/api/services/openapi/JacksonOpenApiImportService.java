package dev.hoori.api.services.openapi;

import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import dev.hoori.api.core.model.WorkspaceEntry;
import dev.hoori.api.core.service.OpenApiImportService;
import dev.hoori.api.core.service.ServiceException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Jackson tree-model implementation of {@link OpenApiImportService} supporting OpenAPI 3.x and
 * Swagger 2.0 in both JSON and YAML formats with zero reflection.
 */
public final class JacksonOpenApiImportService implements OpenApiImportService {

  private static final long MAX_FILE_SIZE = 16L << 20;
  private static final int MAX_SCHEMA_DEPTH = 4;

  private static final class Mappers {
    static final JsonMapper JSON =
        JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
    static final YAMLMapper YAML = YAMLMapper.builder().build();

    private Mappers() {}
  }

  @Override
  public WorkspaceEntry.Folder importFile(Path file) throws ServiceException {
    Objects.requireNonNull(file, "file");
    try {
      if (Files.size(file) > MAX_FILE_SIZE) {
        throw new ServiceException("OpenAPI file exceeds the 16 MB limit.");
      }
      String content = Files.readString(file, StandardCharsets.UTF_8);
      String fileName = file.getFileName() == null
          ? "OpenAPI"
          : stripExtension(file.getFileName().toString());
      return importSpec(content, fileName);
    } catch (IOException e) {
      throw new ServiceException("Could not read OpenAPI file: " + e.getMessage(), e);
    }
  }

  @Override
  public WorkspaceEntry.Folder importSpec(String content, String fallbackName)
      throws ServiceException {
    Objects.requireNonNull(content, "content");
    String trimmed = content.trim();
    if (trimmed.isEmpty()) {
      throw new ServiceException("OpenAPI specification is empty.");
    }
    JsonNode root = parseDocument(trimmed);
    if (!root.isObject()) {
      throw new ServiceException("OpenAPI specification root must be an object.");
    }
    if (!root.has("openapi") && !root.has("swagger")) {
      throw new ServiceException("Document is missing an 'openapi' or 'swagger' version field.");
    }
    JsonNode paths = root.get("paths");
    if (paths == null || !paths.isObject()) {
      throw new ServiceException("OpenAPI specification does not contain a 'paths' object.");
    }

    String title = extractTitle(root, fallbackName);
    String baseUrl = extractBaseUrl(root);
    Map<String, RequestAuth> securitySchemes = extractSecuritySchemes(root);
    RequestAuth defaultAuth = resolveSecurity(root.get("security"), securitySchemes);

    var tagged = new LinkedHashMap<String, List<WorkspaceEntry>>();
    var untagged = new ArrayList<WorkspaceEntry>();

    for (var pathEntry : paths.properties()) {
      String rawPath = pathEntry.getKey();
      JsonNode pathItem = pathEntry.getValue();
      if (!pathItem.isObject()) {
        continue;
      }
      JsonNode pathParams = pathItem.get("parameters");
      for (var method : HttpMethod.values()) {
        JsonNode op = pathItem.get(method.name().toLowerCase(Locale.ROOT));
        if (op == null || !op.isObject()) {
          continue;
        }
        HttpRequestSpec spec = buildRequest(
            root, method, baseUrl, rawPath, pathParams, op, securitySchemes, defaultAuth);
        String tag = firstTag(op);
        var saved = new WorkspaceEntry.SavedRequest(spec);
        if (tag == null) {
          untagged.add(saved);
        } else {
          tagged.computeIfAbsent(tag, _ -> new ArrayList<>()).add(saved);
        }
      }
    }

    if (tagged.isEmpty() && untagged.isEmpty()) {
      throw new ServiceException("OpenAPI specification contains no HTTP operations.");
    }

    var children = new ArrayList<WorkspaceEntry>();
    tagged.forEach((tag, items) ->
        children.add(new WorkspaceEntry.Folder(UUID.randomUUID(), tag, true, items)));
    children.addAll(untagged);
    return new WorkspaceEntry.Folder(UUID.randomUUID(), title, true, children);
  }

  private static JsonNode parseDocument(String trimmed) throws ServiceException {
    if (trimmed.startsWith("{")) {
      try {
        return Mappers.JSON.readTree(trimmed);
      } catch (JacksonException _) {
        // Fall through to YAML parser so flow-style YAML documents starting with '{' also parse.
      }
    }
    try {
      return Mappers.YAML.readTree(trimmed);
    } catch (JacksonException e) {
      var loc = e.getLocation();
      String where =
          loc == null ? "" : " at line " + loc.getLineNr() + ", column " + loc.getColumnNr();
      throw new ServiceException("Could not parse OpenAPI JSON/YAML" + where + ".", e);
    }
  }

  private static HttpRequestSpec buildRequest(
      JsonNode root,
      HttpMethod method,
      String baseUrl,
      String rawPath,
      JsonNode pathParams,
      JsonNode op,
      Map<String, RequestAuth> securitySchemes,
      RequestAuth defaultAuth) {
    String normalizedPath = convertPathParams(rawPath);
    String url = joinUrl(baseUrl, normalizedPath);
    String name = extractOperationName(op, method, rawPath);

    var queryParams = new ArrayList<KeyValue>();
    var headers = new ArrayList<KeyValue>();
    collectParameters(root, pathParams, queryParams, headers);
    collectParameters(root, op.get("parameters"), queryParams, headers);

    RequestAuth auth =
        op.has("security") ? resolveSecurity(op.get("security"), securitySchemes) : defaultAuth;
    RequestBody body = extractRequestBody(root, op);

    return new HttpRequestSpec(
        UUID.randomUUID(),
        name,
        method,
        url,
        queryParams,
        headers,
        auth,
        body,
        HttpRequestSpec.DEFAULT_TIMEOUT);
  }

  private static void collectParameters(
      JsonNode root, JsonNode paramsNode, List<KeyValue> queryParams, List<KeyValue> headers) {
    if (paramsNode == null || !paramsNode.isArray()) {
      return;
    }
    for (JsonNode rawParam : paramsNode) {
      JsonNode param = deref(root, rawParam);
      if (param == null || !param.isObject()) {
        continue;
      }
      String in = text(param, "in");
      String name = text(param, "name");
      if (name == null || name.isBlank()) {
        continue;
      }
      boolean required = param.has("required") && param.get("required").asBoolean(false);
      String value = exampleScalar(param);
      var kv = new KeyValue(name, value, required);
      if ("query".equalsIgnoreCase(in)) {
        upsertKeyValue(queryParams, kv);
      } else if ("header".equalsIgnoreCase(in)) {
        upsertKeyValue(headers, kv);
      }
    }
  }

  private static void upsertKeyValue(List<KeyValue> list, KeyValue entry) {
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i).name().equalsIgnoreCase(entry.name())) {
        list.set(i, entry);
        return;
      }
    }
    list.add(entry);
  }

  private static RequestBody extractRequestBody(JsonNode root, JsonNode op) {
    JsonNode bodyNode = deref(root, op.get("requestBody"));
    if (bodyNode != null && bodyNode.isObject()) {
      return extractOpenApi3Body(root, bodyNode);
    }
    // Swagger 2.0 body or formData parameter
    JsonNode params = op.get("parameters");
    if (params != null && params.isArray()) {
      return extractSwagger2Body(root, params);
    }
    return RequestBody.NONE;
  }

  private static RequestBody extractOpenApi3Body(JsonNode root, JsonNode bodyNode) {
    JsonNode content = bodyNode.get("content");
    if (content == null || !content.isObject()) {
      return RequestBody.NONE;
    }
    for (var entry : content.properties()) {
      String mediaType = entry.getKey().toLowerCase(Locale.ROOT);
      JsonNode mediaObj = entry.getValue();
      if (mediaType.contains("application/json") || mediaType.contains("+json")) {
        return new RequestBody.Json(buildJsonExample(root, mediaObj));
      }
      if (mediaType.contains("application/x-www-form-urlencoded")) {
        return new RequestBody.FormUrlEncoded(buildFormFields(root, mediaObj));
      }
    }
    var first = content.properties().iterator();
    if (first.hasNext()) {
      var entry = first.next();
      return new RequestBody.Raw(entry.getKey(), exampleScalar(entry.getValue()));
    }
    return RequestBody.NONE;
  }

  private static RequestBody extractSwagger2Body(JsonNode root, JsonNode params) {
    var formFields = new ArrayList<KeyValue>();
    for (JsonNode rawParam : params) {
      JsonNode param = deref(root, rawParam);
      if (param == null || !param.isObject()) {
        continue;
      }
      String in = text(param, "in");
      if ("body".equalsIgnoreCase(in)) {
        return new RequestBody.Json(buildJsonExample(root, param));
      }
      if ("formData".equalsIgnoreCase(in)) {
        String name = text(param, "name");
        if (name != null && !name.isBlank()) {
          formFields.add(KeyValue.of(name, exampleScalar(param)));
        }
      }
    }
    return formFields.isEmpty() ? RequestBody.NONE : new RequestBody.FormUrlEncoded(formFields);
  }

  private static String buildJsonExample(JsonNode root, JsonNode holder) {
    if (holder == null || !holder.isObject()) {
      return "{}";
    }
    if (holder.has("example")) {
      return prettyJson(holder.get("example"));
    }
    JsonNode schema = deref(root, holder.get("schema"));
    if (schema == null || !schema.isObject()) {
      return "{}";
    }
    JsonNode synthesized = synthesizeSchema(root, schema, 0);
    return prettyJson(synthesized);
  }

  private static List<KeyValue> buildFormFields(JsonNode root, JsonNode mediaObj) {
    var fields = new ArrayList<KeyValue>();
    JsonNode schema = deref(root, mediaObj.get("schema"));
    if (schema == null || !schema.isObject()) {
      return fields;
    }
    JsonNode props = schema.get("properties");
    if (props != null && props.isObject()) {
      for (var prop : props.properties()) {
        fields.add(KeyValue.of(prop.getKey(), exampleScalar(deref(root, prop.getValue()))));
      }
    }
    return fields;
  }

  private static JsonNode synthesizeSchema(JsonNode root, JsonNode rawSchema, int depth) {
    JsonNode schema = deref(root, rawSchema);
    if (schema == null || !schema.isObject() || depth > MAX_SCHEMA_DEPTH) {
      return Mappers.JSON.createObjectNode();
    }
    if (schema.has("example")) {
      return schema.get("example");
    }
    if (schema.has("default")) {
      return schema.get("default");
    }
    String type = text(schema, "type");
    if ("object".equals(type) || schema.has("properties")) {
      var obj = Mappers.JSON.createObjectNode();
      JsonNode props = schema.get("properties");
      if (props != null && props.isObject()) {
        for (var prop : props.properties()) {
          obj.set(prop.getKey(), synthesizeSchema(root, prop.getValue(), depth + 1));
        }
      }
      return obj;
    }
    if ("array".equals(type)) {
      var arr = Mappers.JSON.createArrayNode();
      if (schema.has("items")) {
        arr.add(synthesizeSchema(root, schema.get("items"), depth + 1));
      }
      return arr;
    }
    if ("integer".equals(type) || "number".equals(type)) {
      return Mappers.JSON.getNodeFactory().numberNode(0);
    }
    if ("boolean".equals(type)) {
      return Mappers.JSON.getNodeFactory().booleanNode(false);
    }
    return Mappers.JSON.getNodeFactory().stringNode("");
  }

  private static Map<String, RequestAuth> extractSecuritySchemes(JsonNode root) {
    var map = new LinkedHashMap<String, RequestAuth>();
    JsonNode schemes = root.has("components") && root.get("components").isObject()
        ? root.get("components").get("securitySchemes")
        : root.get("securityDefinitions");
    if (schemes == null || !schemes.isObject()) {
      return map;
    }
    for (var entry : schemes.properties()) {
      JsonNode scheme = entry.getValue();
      if (!scheme.isObject()) {
        continue;
      }
      RequestAuth parsed = parseSecurityScheme(scheme);
      if (!(parsed instanceof RequestAuth.None)) {
        map.put(entry.getKey(), parsed);
      }
    }
    return map;
  }

  private static RequestAuth parseSecurityScheme(JsonNode scheme) {
    String type = text(scheme, "type");
    if (type == null) {
      return RequestAuth.NONE;
    }
    if ("http".equalsIgnoreCase(type)) {
      String httpScheme = text(scheme, "scheme");
      if ("bearer".equalsIgnoreCase(httpScheme)) {
        return new RequestAuth.Bearer("{{token}}");
      }
      if ("basic".equalsIgnoreCase(httpScheme)) {
        return new RequestAuth.Basic("{{username}}", "{{password}}");
      }
    } else if ("basic".equalsIgnoreCase(type)) {
      return new RequestAuth.Basic("{{username}}", "{{password}}");
    } else if ("apiKey".equalsIgnoreCase(type)) {
      String name = text(scheme, "name");
      String in = text(scheme, "in");
      if (name != null && !name.isBlank()) {
        var loc = "query".equalsIgnoreCase(in)
            ? RequestAuth.ApiKeyLocation.QUERY
            : RequestAuth.ApiKeyLocation.HEADER;
        return new RequestAuth.ApiKey(name, "{{apiKey}}", loc);
      }
    }
    return RequestAuth.NONE;
  }

  private static RequestAuth resolveSecurity(
      JsonNode securityNode, Map<String, RequestAuth> schemes) {
    if (securityNode == null || !securityNode.isArray() || schemes.isEmpty()) {
      return RequestAuth.NONE;
    }
    for (JsonNode requirement : securityNode) {
      if (!requirement.isObject()) {
        continue;
      }
      for (var entry : requirement.properties()) {
        RequestAuth found = schemes.get(entry.getKey());
        if (found != null) {
          return found;
        }
      }
    }
    return RequestAuth.NONE;
  }

  private static JsonNode deref(JsonNode root, JsonNode node) {
    if (node == null || !node.isObject() || !node.has("$ref")) {
      return node;
    }
    String ref = text(node, "$ref");
    if (ref == null || !ref.startsWith("#/")) {
      return node;
    }
    JsonNode current = root;
    for (String part : ref.substring(2).split("/")) {
      String decoded = part.replace("~1", "/").replace("~0", "~");
      if (current == null || !current.isObject()) {
        return node;
      }
      current = current.get(decoded);
    }
    return current != null ? current : node;
  }

  private static String extractTitle(JsonNode root, String fallbackName) {
    JsonNode info = root.get("info");
    if (info != null && info.isObject()) {
      String title = text(info, "title");
      if (title != null && !title.isBlank()) {
        return title.trim();
      }
    }
    return fallbackName == null || fallbackName.isBlank() ? "Imported API" : fallbackName.trim();
  }

  private static String extractBaseUrl(JsonNode root) {
    JsonNode servers = root.get("servers");
    if (servers != null && servers.isArray() && !servers.isEmpty()) {
      String url = text(servers.get(0), "url");
      if (url != null && !url.isBlank()) {
        return convertPathParams(url.trim());
      }
    }
    String host = text(root, "host");
    if (host != null && !host.isBlank()) {
      String scheme = "https";
      JsonNode schemes = root.get("schemes");
      if (schemes != null
          && schemes.isArray()
          && !schemes.isEmpty()
          && schemes.get(0).isString()) {
        scheme = schemes.get(0).stringValue();
      }
      String basePath = text(root, "basePath");
      return scheme + "://" + host + (basePath == null ? "" : basePath);
    }
    return "{{baseUrl}}";
  }

  private static String extractOperationName(JsonNode op, HttpMethod method, String rawPath) {
    String summary = text(op, "summary");
    if (summary != null && !summary.isBlank()) {
      return summary.trim();
    }
    String opId = text(op, "operationId");
    if (opId != null && !opId.isBlank()) {
      return opId.trim();
    }
    return method.name() + " " + rawPath;
  }

  private static String firstTag(JsonNode op) {
    JsonNode tags = op.get("tags");
    if (tags != null && tags.isArray() && !tags.isEmpty() && tags.get(0).isString()) {
      String tag = tags.get(0).stringValue().trim();
      return tag.isEmpty() ? null : tag;
    }
    return null;
  }

  private static String convertPathParams(String path) {
    // Convert single-brace OpenAPI path variables `{id}` into HooriAPI `{{id}}`.
    var out = new StringBuilder(path.length() + 8);
    int len = path.length();
    for (int i = 0; i < len; i++) {
      char c = path.charAt(i);
      if (c == '{'
          && (i == 0 || path.charAt(i - 1) != '{')
          && (i + 1 >= len || path.charAt(i + 1) != '{')) {
        out.append("{{");
      } else if (c == '}'
          && (i == 0 || path.charAt(i - 1) != '}')
          && (i + 1 >= len || path.charAt(i + 1) != '}')) {
        out.append("}}");
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  private static String joinUrl(String base, String path) {
    String cleanBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    String cleanPath = path.startsWith("/") ? path : "/" + path;
    return cleanBase + cleanPath;
  }

  private static String exampleScalar(JsonNode node) {
    if (node == null || !node.isObject()) {
      return "";
    }
    if (node.has("example") && node.get("example").isValueNode()) {
      return node.get("example").asString("");
    }
    if (node.has("default") && node.get("default").isValueNode()) {
      return node.get("default").asString("");
    }
    JsonNode schema = node.get("schema");
    if (schema != null && schema.isObject()) {
      if (schema.has("example") && schema.get("example").isValueNode()) {
        return schema.get("example").asString("");
      }
      if (schema.has("default") && schema.get("default").isValueNode()) {
        return schema.get("default").asString("");
      }
    }
    return "";
  }

  private static String prettyJson(JsonNode node) {
    try {
      return Mappers.JSON.writeValueAsString(node);
    } catch (JacksonException _) {
      return "{}";
    }
  }

  private static String text(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode child = node.get(field);
    return child != null && child.isString() ? child.stringValue() : null;
  }

  private static String stripExtension(String name) {
    int dot = name.lastIndexOf('.');
    return dot > 0 ? name.substring(0, dot) : name;
  }
}
