package dev.hoori.api.core.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** A named set of variables that can be interpolated into HTTP requests via {@code {{name}}}. */
public record Environment(UUID id, String name, List<EnvironmentVariable> variables) {

  /** Sentinel environment containing no variables. */
  public static final Environment EMPTY =
      new Environment(new UUID(0L, 0L), "No Environment", List.of());

  public Environment {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(name, "name");
    variables = List.copyOf(Objects.requireNonNull(variables, "variables"));
  }

  /** Returns a copy with an updated name. */
  public Environment withName(String next) {
    return new Environment(id, next, variables);
  }

  /** Returns a copy with updated variables. */
  public Environment withVariables(List<EnvironmentVariable> next) {
    return new Environment(id, name, next);
  }

  /** Returns a map of all enabled variables with non-blank names; later entries win. */
  public Map<String, String> enabledVariables() {
    if (variables.isEmpty()) {
      return Map.of();
    }
    var map = new LinkedHashMap<String, String>();
    for (var entry : variables) {
      if (entry.enabled() && !entry.name().isBlank()) {
        map.put(entry.name().trim(), entry.value());
      }
    }
    return Map.copyOf(map);
  }
}
