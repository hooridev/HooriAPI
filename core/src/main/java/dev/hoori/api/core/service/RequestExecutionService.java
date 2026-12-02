package dev.hoori.api.core.service;

import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.HttpResponseData;
import java.util.concurrent.CompletableFuture;

/**
 * Executes HTTP requests asynchronously against local or remote endpoints. Cancelling the returned
 * future cancels the in-flight request where supported by the transport.
 */
public interface RequestExecutionService {

  /**
   * Resolves {@code request} against {@code environment} and sends it asynchronously.
   *
   * @param request the request specification to execute
   * @param environment active environment for {@code {{variable}}} interpolation (may be {@link
   *     Environment#EMPTY})
   * @return future completing with the response or failing with a {@link ServiceException}
   */
  CompletableFuture<HttpResponseData> execute(HttpRequestSpec request, Environment environment);
}
