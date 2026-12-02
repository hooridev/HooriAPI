package dev.hoori.api.app;

import static com.rethinkj.ui.El.col;
import static com.rethinkj.ui.El.row;
import static com.rethinkj.ui.kit.Button.button;
import static com.rethinkj.ui.kit.EmptyState.emptyState;
import static com.rethinkj.ui.kit.Label.label;

import com.rethinkj.ui.App;
import com.rethinkj.ui.El;
import com.rethinkj.ui.Style;
import com.rethinkj.ui.Work;
import com.rethinkj.ui.editor.CodeEditor;
import com.rethinkj.ui.json.Json;
import com.rethinkj.ui.kit.Badge;
import com.rethinkj.ui.kit.Button;
import com.rethinkj.ui.kit.Callout;
import com.rethinkj.ui.kit.Card;
import com.rethinkj.ui.kit.Divider;
import com.rethinkj.ui.kit.Label;
import com.rethinkj.ui.kit.Menu;
import com.rethinkj.ui.kit.Properties;
import com.rethinkj.ui.kit.Segmented;
import com.rethinkj.ui.kit.Select;
import com.rethinkj.ui.kit.Split;
import com.rethinkj.ui.kit.Symbol;
import com.rethinkj.ui.kit.Tabs;
import com.rethinkj.ui.kit.TextField;
import com.rethinkj.ui.kit.Theme;
import dev.hoori.api.core.curl.CurlCodec;
import dev.hoori.api.core.model.HistoryEntry;
import dev.hoori.api.core.model.HttpMethod;
import dev.hoori.api.core.model.HttpRequestSpec;
import dev.hoori.api.core.model.HttpResponseData;
import dev.hoori.api.core.model.KeyValue;
import dev.hoori.api.core.model.RequestAuth;
import dev.hoori.api.core.model.RequestBody;
import dev.hoori.api.core.model.ResponseCookie;
import dev.hoori.api.core.model.UrlQuerySync;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Interactive HTTP request editor and response inspector tab. */
final class RequestTab implements AppTab {

  private enum RequestSection {
    PARAMS,
    HEADERS,
    AUTH,
    BODY
  }

  private enum ResponseSection {
    BODY,
    HEADERS,
    COOKIES
  }

  private enum AuthKind {
    NONE("No Auth"),
    BEARER("Bearer Token"),
    BASIC("Basic Auth"),
    API_KEY("API Key");

    final String title;

    AuthKind(String title) {
      this.title = title;
    }

    static AuthKind of(RequestAuth auth) {
      return switch (auth) {
        case RequestAuth.None _ -> NONE;
        case RequestAuth.Bearer _ -> BEARER;
        case RequestAuth.Basic _ -> BASIC;
        case RequestAuth.ApiKey _ -> API_KEY;
      };
    }
  }

  private enum BodyKind {
    NONE("None"),
    JSON("JSON"),
    FORM("Form"),
    RAW("Raw");

    final String title;

    BodyKind(String title) {
      this.title = title;
    }

    static BodyKind of(RequestBody body) {
      return switch (body) {
        case RequestBody.None _ -> NONE;
        case RequestBody.Json _ -> JSON;
        case RequestBody.FormUrlEncoded _ -> FORM;
        case RequestBody.Raw _ -> RAW;
      };
    }
  }

  private static final List<HttpMethod> METHODS = List.of(HttpMethod.values());
  private static final List<AuthKind> AUTH_KINDS = List.of(AuthKind.values());
  private static final List<BodyKind> BODY_KINDS = List.of(BodyKind.values());
  private static final List<RequestAuth.ApiKeyLocation> API_KEY_LOCATIONS =
      List.of(RequestAuth.ApiKeyLocation.values());

  HttpRequestSpec spec;
  HttpRequestSpec savedSpec;
  String urlInput;
  final Menu.State methodMenu = new Menu.State();
  final Menu.State authKindMenu = new Menu.State();
  final Menu.State apiKeyLocationMenu = new Menu.State();
  final CodeEditor.State jsonEditor = new CodeEditor.State();
  final CodeEditor.State rawEditor = new CodeEditor.State();
  final CodeEditor.State responseEditor = new CodeEditor.State();
  Split.Position split = Split.Position.share(0.48f);

  RequestSection requestSection = RequestSection.PARAMS;
  ResponseSection responseSection = ResponseSection.BODY;
  boolean revealSecret;

  boolean sending;
  private Work pendingWork;
  private CompletableFuture<HttpResponseData> pendingFuture;
  HttpResponseData response;
  String formattedResponse;
  List<ResponseCookie> responseCookies = List.of();
  String error;

  RequestTab(HttpRequestSpec spec, boolean persisted) {
    this.spec = spec;
    this.savedSpec = persisted ? spec : null;
    this.urlInput = UrlQuerySync.formatDisplayUrl(spec.url(), spec.queryParams());
  }

  String tabTitle() {
    String name = spec.name().isBlank() ? "Request" : spec.name();
    return spec.method().name() + " " + name;
  }

  boolean dirty() {
    return savedSpec == null || !savedSpec.equals(spec);
  }

  void markSaved(HttpRequestSpec persisted) {
    this.spec = persisted;
    this.savedSpec = persisted;
  }

  @Override
  public Tabs.Tab descriptor() {
    return new Tabs.Tab(tabTitle(), true, dirty(), Symbol.GLOBE, null, sending);
  }

  @Override
  public void onClose() {
    cancel();
  }

  void cancel() {
    if (pendingFuture != null) {
      pendingFuture.cancel(true);
      pendingFuture = null;
    }
    if (pendingWork != null) {
      pendingWork.cancel();
      pendingWork = null;
    }
    sending = false;
  }

  void send(AppState state) {
    if (sending) {
      cancel();
      return;
    }
    var env = state.activeEnvironment;
    HttpRequestSpec toSend =
        state.cookiesEnabled ? state.cookieJar.applyTo(spec, env, Instant.now()) : spec;
    sending = true;
    error = null;
    var future = state.services.requests().execute(toSend, env);
    pendingFuture = future;
    long started = System.nanoTime();
    pendingWork = state.app.background(
        "execute " + toSend.method() + " request",
        () -> {
          try {
            return future.join();
          } catch (CompletionException ce) {
            Throwable cause = ce.getCause() != null ? ce.getCause() : ce;
            if (cause instanceof Exception e) {
              throw e;
            }
            throw new IllegalStateException(cause);
          }
        },
        result -> {
          sending = false;
          pendingWork = null;
          pendingFuture = null;
          response = result;
          formattedResponse = formatBody(result);
          responseCookies = result.cookies();
          error = null;
          if (state.cookiesEnabled && !responseCookies.isEmpty()) {
            state.captureResponseCookies(result.finalUrl(), responseCookies);
          }
          state.recordHistory(new HistoryEntry(
              UUID.randomUUID(),
              Instant.now(),
              toSend.method(),
              toSend.url(),
              result.statusCode(),
              result.duration(),
              null));
        },
        failure -> {
          sending = false;
          pendingWork = null;
          pendingFuture = null;
          response = null;
          formattedResponse = null;
          responseCookies = List.of();
          error = failure.getMessage() != null ? failure.getMessage() : "Request failed.";
          Duration elapsed = Duration.ofNanos(Math.max(0L, System.nanoTime() - started));
          state.recordHistory(new HistoryEntry(
              UUID.randomUUID(), Instant.now(), toSend.method(), toSend.url(), 0, elapsed, error));
        });
  }

  @Override
  public El view(AppState state, App<AppState> app) {
    Theme t = Theme.CURRENT.get();
    El bar = row()
        .wFull()
        .padding(t.space().m())
        .gap(t.space().s())
        .align(Style.Align.CENTER)
        .child(Select.select(
                METHODS,
                spec.method(),
                Enum::name,
                methodMenu,
                method -> spec = spec.withMethod(method))
            .key("method")
            .w(110))
        .child(TextField.textField(
                urlInput,
                "https://api.example.com/v1/resource (or paste cURL)",
                value -> onUrlChanged(state, value))
            .key("url")
            .grow(1))
        .child(Button.icon(
                Button.Variant.SECONDARY, Symbol.COPY, "Copy as cURL", () -> state.copyAsCurl(spec))
            .key("copy-curl"))
        .child(
            button(Button.Variant.SECONDARY, Symbol.SAVE, "Save", () -> state.saveRequestTab(this))
                .key("save-request"))
        .child(
            sending
                ? button(Button.Variant.SECONDARY, Symbol.STOP, "Cancel", this::cancel)
                    .key("send")
                : button(Button.Variant.PRIMARY, Symbol.PLAY, "Send", () -> send(state))
                    .key("send"));

    return col()
        .wFull()
        .hFull()
        .child(bar)
        .child(Divider.divider())
        .child(Split.split(
                Split.Direction.COLUMN,
                split,
                Split.Position.share(0.48f),
                next -> split = next,
                requestPane(app).label("Request"),
                160,
                responsePane(app).label("Response"),
                140)
            .grow(1));
  }

  private void onUrlChanged(AppState state, String value) {
    if (CurlCodec.looksLikeCurl(value)) {
      try {
        HttpRequestSpec parsed = CurlCodec.parse(value);
        String name = savedSpec != null ? spec.name() : parsed.name();
        spec = new HttpRequestSpec(
            spec.id(),
            name,
            parsed.method(),
            parsed.url(),
            parsed.queryParams(),
            parsed.headers(),
            parsed.auth(),
            parsed.body(),
            spec.timeout());
        urlInput = UrlQuerySync.formatDisplayUrl(spec.url(), spec.queryParams());
        state.message = "Imported cURL command";
        return;
      } catch (IllegalArgumentException _) {
        // Keep raw text while the user is still typing or editing.
      }
    }
    urlInput = value;
    var synced = UrlQuerySync.parse(value, spec.queryParams());
    spec = spec.withUrl(synced.baseUrl()).withQueryParams(synced.queryParams());
  }

  private void onParamsChanged(List<KeyValue> next) {
    spec = spec.withQueryParams(next);
    urlInput = UrlQuerySync.formatDisplayUrl(spec.url(), next);
  }

  private El requestPane(App<AppState> app) {
    Theme t = Theme.CURRENT.get();
    El tabsBar = row()
        .wFull()
        .padding(t.space().s(), t.space().m())
        .gap(t.space().m())
        .align(Style.Align.CENTER)
        .child(Segmented.segmented(
                List.of(RequestSection.values()),
                requestSection,
                this::requestSectionLabel,
                next -> requestSection = next)
            .key("request-sections"));

    El body = switch (requestSection) {
      case PARAMS ->
        KeyValueEditor.view(
            "param",
            "Parameter name",
            "Value",
            "Add Parameter",
            spec.queryParams(),
            this::onParamsChanged);
      case HEADERS ->
        KeyValueEditor.view(
            "header",
            "Header name",
            "Value",
            "Add Header",
            spec.headers(),
            next -> spec = spec.withHeaders(next));
      case AUTH -> authPane();
      case BODY -> bodyPane(app);
    };

    return col().wFull().hFull().child(tabsBar).child(Divider.divider()).child(body.grow(1));
  }

  private String requestSectionLabel(RequestSection section) {
    return switch (section) {
      case PARAMS -> countLabel("Params", spec.queryParams().size());
      case HEADERS -> countLabel("Headers", spec.headers().size());
      case AUTH -> spec.auth() instanceof RequestAuth.None ? "Auth" : "Auth *";
      case BODY -> spec.body() instanceof RequestBody.None ? "Body" : "Body *";
    };
  }

  private El authPane() {
    Theme t = Theme.CURRENT.get();
    AuthKind currentKind = AuthKind.of(spec.auth());
    El content = col()
        .wFull()
        .padding(t.space().m())
        .gap(t.space().m())
        .child(row()
            .wFull()
            .gap(t.space().m())
            .align(Style.Align.CENTER)
            .child(label(Label.Variant.MUTED, "Auth Type").w(110))
            .child(Select.select(
                    AUTH_KINDS, currentKind, kind -> kind.title, authKindMenu, this::selectAuthKind)
                .key("auth-type")
                .w(200)));

    switch (spec.auth()) {
      case RequestAuth.None _ ->
        content.child(label(
            Label.Variant.MUTED,
            "This request does not use authentication. Choose Bearer, Basic, or API Key above"
                + " (supports {{variable}} placeholders)."));
      case RequestAuth.Bearer bearer ->
        content.child(fieldRow(
            "Token",
            TextField.revealable(
                    TextField.passwordField(
                            bearer.token(),
                            "Bearer token or {{apiToken}}",
                            value -> spec = spec.withAuth(new RequestAuth.Bearer(value)))
                        .key("auth-bearer-token"),
                    revealSecret,
                    () -> revealSecret = !revealSecret)
                .grow(1)));
      case RequestAuth.Basic basic -> {
        content.child(fieldRow(
            "Username",
            TextField.textField(
                    basic.username(),
                    "Username or {{user}}",
                    value -> spec = spec.withAuth(new RequestAuth.Basic(value, basic.password())))
                .key("auth-basic-username")
                .grow(1)));
        content.child(fieldRow(
            "Password",
            TextField.revealable(
                    TextField.passwordField(
                            basic.password(),
                            "Password or {{password}}",
                            value -> spec =
                                spec.withAuth(new RequestAuth.Basic(basic.username(), value)))
                        .key("auth-basic-password"),
                    revealSecret,
                    () -> revealSecret = !revealSecret)
                .grow(1)));
      }
      case RequestAuth.ApiKey apiKey -> {
        content.child(fieldRow(
            "Key Name",
            TextField.textField(
                    apiKey.name(),
                    "X-API-Key",
                    value -> spec = spec.withAuth(
                        new RequestAuth.ApiKey(value, apiKey.value(), apiKey.location())))
                .key("auth-apikey-name")
                .grow(1)));
        content.child(fieldRow(
            "Value",
            TextField.revealable(
                    TextField.passwordField(
                            apiKey.value(),
                            "API key or {{apiKey}}",
                            value -> spec = spec.withAuth(
                                new RequestAuth.ApiKey(apiKey.name(), value, apiKey.location())))
                        .key("auth-apikey-value"),
                    revealSecret,
                    () -> revealSecret = !revealSecret)
                .grow(1)));
        content.child(fieldRow(
            "Add To",
            Select.select(
                    API_KEY_LOCATIONS,
                    apiKey.location(),
                    loc -> loc == RequestAuth.ApiKeyLocation.HEADER ? "Header" : "Query Param",
                    apiKeyLocationMenu,
                    loc -> spec =
                        spec.withAuth(new RequestAuth.ApiKey(apiKey.name(), apiKey.value(), loc)))
                .key("auth-apikey-location")
                .w(200)));
      }
    }
    return content.grow(1).scroll().scrollbars(t.scrollbars());
  }

  private void selectAuthKind(AuthKind kind) {
    revealSecret = false;
    spec = spec.withAuth(
        switch (kind) {
          case NONE -> RequestAuth.NONE;
          case BEARER -> new RequestAuth.Bearer("");
          case BASIC -> new RequestAuth.Basic("", "");
          case API_KEY ->
            new RequestAuth.ApiKey("X-API-Key", "", RequestAuth.ApiKeyLocation.HEADER);
        });
  }

  private El bodyPane(App<AppState> app) {
    Theme t = Theme.CURRENT.get();
    BodyKind kind = BodyKind.of(spec.body());
    El header = row()
        .wFull()
        .padding(t.space().s(), t.space().m())
        .gap(t.space().m())
        .align(Style.Align.CENTER)
        .child(Segmented.segmented(BODY_KINDS, kind, k -> k.title, this::selectBodyKind)
            .key("body-type"));

    if (spec.body() instanceof RequestBody.Json json) {
      header.child(button(Button.Variant.GHOST, "Format JSON", () -> {
            var formatted = Json.format(json.content());
            if (formatted.text() != null) {
              spec = spec.withBody(new RequestBody.Json(formatted.text()));
            }
          })
          .key("format-json"));
    }

    El editor = switch (spec.body()) {
      case RequestBody.None _ ->
        col()
            .wFull()
            .padding(t.space().l())
            .child(label(Label.Variant.MUTED, "This request does not have a body."));
      case RequestBody.Json json ->
        CodeEditor.codeEditor(
                app,
                json.content(),
                "{\n  \"key\": \"value\"\n}",
                jsonEditor,
                Json.of(),
                value -> spec = spec.withBody(new RequestBody.Json(value)))
            .key("body-json-editor")
            .grow(1)
            .wFull();
      case RequestBody.FormUrlEncoded form ->
        KeyValueEditor.view(
            "form",
            "Field name",
            "Value",
            "Add Field",
            form.fields(),
            next -> spec = spec.withBody(new RequestBody.FormUrlEncoded(next)));
      case RequestBody.Raw raw ->
        col()
            .wFull()
            .grow(1)
            .child(row()
                .wFull()
                .padding(t.space().s(), t.space().m())
                .gap(t.space().s())
                .align(Style.Align.CENTER)
                .child(label(Label.Variant.MUTED, "Content-Type").w(110))
                .child(TextField.textField(
                        raw.contentType(),
                        RequestBody.Raw.DEFAULT_CONTENT_TYPE,
                        ct -> spec = spec.withBody(new RequestBody.Raw(ct, raw.content())))
                    .key("body-raw-content-type")
                    .w(240)))
            .child(Divider.divider())
            .child(CodeEditor.codeEditor(
                    app,
                    raw.content(),
                    "Raw payload...",
                    rawEditor,
                    null,
                    value -> spec = spec.withBody(new RequestBody.Raw(raw.contentType(), value)))
                .key("body-raw-editor")
                .grow(1)
                .wFull());
    };

    return col().wFull().hFull().child(header).child(Divider.divider()).child(editor.grow(1));
  }

  private void selectBodyKind(BodyKind kind) {
    spec = spec.withBody(
        switch (kind) {
          case NONE -> RequestBody.NONE;
          case JSON -> new RequestBody.Json("");
          case FORM -> new RequestBody.FormUrlEncoded(List.of());
          case RAW -> new RequestBody.Raw(RequestBody.Raw.DEFAULT_CONTENT_TYPE, "");
        });
  }

  private El responsePane(App<AppState> app) {
    Theme t = Theme.CURRENT.get();
    El content;
    if (error != null) {
      content = col()
          .grow(1)
          .padding(t.space().l())
          .child(Callout.callout(Callout.Kind.DANGER, "Request failed", error));
    } else if (response == null) {
      content = emptyState(
          Symbol.GLOBE,
          sending ? "Sending request..." : "No response yet",
          sending
              ? "Waiting for the endpoint to respond."
              : "Enter a URL above and press Send to inspect the response.",
          null);
    } else {
      content = switch (responseSection) {
        case BODY ->
          CodeEditor.codeEditor(
                  app,
                  formattedResponse == null ? "" : formattedResponse,
                  "Empty response body",
                  responseEditor,
                  response.isJson() ? Json.of() : null,
                  null)
              .key("response-body")
              .grow(1)
              .wFull();
        case HEADERS -> responseHeadersView(app);
        case COOKIES -> responseCookiesView(app);
      };
    }

    return col()
        .wFull()
        .hFull()
        .child(responseToolbar())
        .child(Divider.divider())
        .child(content.grow(1));
  }

  private El responseToolbar() {
    if (response == null) {
      return Card.toolbar("Response", sending ? "In flight" : "Idle");
    }
    return Card.toolbar(
        "Response",
        null,
        Segmented.segmented(
                List.of(ResponseSection.values()),
                responseSection,
                this::responseSectionLabel,
                next -> responseSection = next)
            .key("response-sections"),
        Badge.badge(statusKind(response.statusCode()), Integer.toString(response.statusCode())),
        label(Label.Variant.MUTED, response.duration().toMillis() + " ms"),
        label(Label.Variant.MUTED, formatBytes(response.sizeBytes())));
  }

  private String responseSectionLabel(ResponseSection section) {
    return switch (section) {
      case BODY -> "Body";
      case HEADERS ->
        countLabel("Headers", response == null ? 0 : response.headers().size());
      case COOKIES -> countLabel("Cookies", responseCookies.size());
    };
  }

  private El responseHeadersView(App<AppState> app) {
    if (response.headers().isEmpty()) {
      return emptyState(Symbol.DOCUMENT, "No response headers", null, null);
    }
    Theme t = Theme.CURRENT.get();
    var props = new ArrayList<Properties.Property>(response.headers().size());
    for (var header : response.headers()) {
      props.add(Properties.property(header.name(), header.value()).mono());
    }
    return col()
        .wFull()
        .padding(t.space().m())
        .child(
            Properties.properties(props, app == null ? null : app.clipboard()).wFull())
        .grow(1)
        .scroll()
        .scrollbars(t.scrollbars());
  }

  private El responseCookiesView(App<AppState> app) {
    if (responseCookies.isEmpty()) {
      return emptyState(
          Symbol.SHIELD, "No cookies", "The server did not return any Set-Cookie headers.", null);
    }
    Theme t = Theme.CURRENT.get();
    El list = col().wFull().padding(t.space().m()).gap(t.space().m());
    for (var cookie : responseCookies) {
      var props = new ArrayList<Properties.Property>();
      props.add(Properties.property("Value", cookie.value()).mono());
      if (!cookie.domain().isEmpty()) {
        props.add(Properties.property("Domain", cookie.domain()).mono());
      }
      if (!cookie.path().isEmpty()) {
        props.add(Properties.property("Path", cookie.path()).mono());
      }
      if (!cookie.expires().isEmpty()) {
        props.add(Properties.property("Expires", cookie.expires()).mono());
      }
      var flags = new ArrayList<String>();
      if (cookie.httpOnly()) {
        flags.add("HttpOnly");
      }
      if (cookie.secure()) {
        flags.add("Secure");
      }
      if (!cookie.sameSite().isEmpty()) {
        flags.add("SameSite=" + cookie.sameSite());
      }
      if (!flags.isEmpty()) {
        props.add(Properties.property("Flags", String.join(", ", flags)));
      }
      list.child(Card.card(
          Card.header(cookie.name(), null),
          Properties.properties(props, app == null ? null : app.clipboard()).wFull()));
    }
    return list.grow(1).scroll().scrollbars(t.scrollbars());
  }

  private static El fieldRow(String title, El control) {
    Theme t = Theme.CURRENT.get();
    return row()
        .wFull()
        .gap(t.space().m())
        .align(Style.Align.CENTER)
        .child(label(Label.Variant.MUTED, title).w(110))
        .child(control);
  }

  private static String countLabel(String base, int count) {
    return count == 0 ? base : base + " (" + count + ")";
  }

  private static String formatBody(HttpResponseData data) {
    String raw = data.bodyText();
    if (data.isJson() && !raw.isBlank()) {
      var formatted = Json.format(raw);
      if (formatted.text() != null) {
        return formatted.text();
      }
    }
    return raw;
  }

  private static Badge.Kind statusKind(int code) {
    if (code >= 200 && code < 300) {
      return Badge.Kind.SUCCESS;
    }
    if (code >= 400 && code < 500) {
      return Badge.Kind.WARNING;
    }
    if (code >= 500) {
      return Badge.Kind.DANGER;
    }
    return Badge.Kind.NEUTRAL;
  }

  private static String formatBytes(long bytes) {
    if (bytes < 1024) {
      return bytes + " B";
    }
    return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
  }
}
