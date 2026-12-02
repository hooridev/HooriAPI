package dev.hoori.api.app;

import static com.rethinkj.ui.El.col;
import static com.rethinkj.ui.El.row;
import static com.rethinkj.ui.kit.Button.button;
import static com.rethinkj.ui.kit.Label.label;

import com.rethinkj.ui.El;
import com.rethinkj.ui.FileDialog;
import com.rethinkj.ui.Style;
import com.rethinkj.ui.kit.Button;
import com.rethinkj.ui.kit.Callout;
import com.rethinkj.ui.kit.Dialog;
import com.rethinkj.ui.kit.Label;
import com.rethinkj.ui.kit.Symbol;
import com.rethinkj.ui.kit.TextField;
import com.rethinkj.ui.kit.Theme;
import dev.hoori.api.core.curl.CurlCodec;
import dev.hoori.api.core.model.HttpRequestSpec;
import java.nio.file.Path;
import java.util.List;

/** Modal dialog for importing either a cURL command or an OpenAPI 3.x / Swagger 2.0 spec. */
final class ImportDialog {

  enum Kind {
    CURL,
    OPENAPI
  }

  final Kind kind;
  String text = "";
  Path selectedFile;
  boolean busy;
  String error;

  private ImportDialog(Kind kind) {
    this.kind = kind;
  }

  static ImportDialog curl() {
    return new ImportDialog(Kind.CURL);
  }

  static ImportDialog openApi() {
    return new ImportDialog(Kind.OPENAPI);
  }

  El view(AppState state, Runnable onClose) {
    Theme t = Theme.CURRENT.get();
    String title = kind == Kind.CURL ? "Import cURL" : "Import OpenAPI Specification";
    String placeholder = kind == Kind.CURL
        ? "curl -X POST https://api.example.com/items -H 'Authorization: Bearer {{token}}' -d"
            + " '{\"name\":\"demo\"}'"
        : "Paste OpenAPI 3.x or Swagger 2.0 JSON/YAML here, or choose a file above...";

    El content = col().w(540).gap(t.space().m());

    if (kind == Kind.OPENAPI) {
      El fileBar = row()
          .wFull()
          .gap(t.space().s())
          .align(Style.Align.CENTER)
          .child(button(
                  Button.Variant.SECONDARY,
                  Symbol.FOLDER_OPEN,
                  "Choose File...",
                  busy ? null : () -> chooseFile(state))
              .key("import-choose-file"))
          .child(label(
                  Label.Variant.MUTED,
                  selectedFile == null
                      ? "No file selected"
                      : selectedFile.getFileName().toString())
              .grow(1));
      content.child(fileBar);
    }

    content.child(TextField.codeArea(text, placeholder, next -> {
          text = next;
          error = null;
        })
        .key("import-input")
        .wFull()
        .h(220));

    if (error != null) {
      content.child(Callout.callout(Callout.Kind.DANGER, "Import failed", error));
    }

    boolean canSubmit = !busy && (selectedFile != null || !text.isBlank());
    El confirm = button(
            Button.Variant.PRIMARY,
            busy ? "Importing..." : "Import",
            canSubmit ? () -> submit(state, onClose) : null)
        .key("import-confirm");
    El cancel = button(Button.Variant.SECONDARY, "Cancel", busy ? null : onClose);
    return Dialog.dialog(
        title, content, List.of(cancel, confirm), confirm, busy ? () -> {} : onClose);
  }

  private void chooseFile(AppState state) {
    var dialog = FileDialog.open("Import OpenAPI Specification")
        .filter("OpenAPI (JSON, YAML)", "json", "yaml", "yml")
        .filter("All files", "*");
    state.app.fileDialog(
        selectedFile == null ? dialog : dialog.in(selectedFile.toAbsolutePath().getParent()),
        choice -> {
          if (!choice.cancelled()) {
            selectedFile = choice.path();
            error = null;
          }
        },
        failure -> error = "Could not open file dialog: " + failure);
  }

  private void submit(AppState state, Runnable onClose) {
    if (kind == Kind.CURL) {
      try {
        HttpRequestSpec parsed = CurlCodec.parse(text);
        onClose.run();
        state.openImportedRequest(parsed);
      } catch (IllegalArgumentException invalid) {
        error = invalid.getMessage();
      }
      return;
    }

    busy = true;
    error = null;
    Path file = selectedFile;
    String pasted = text;
    state.app.background(
        "import OpenAPI",
        () -> file != null && pasted.isBlank()
            ? state.services.openApi().importFile(file)
            : state.services.openApi().importSpec(pasted, "Imported API"),
        folder -> {
          busy = false;
          onClose.run();
          state.addImportedFolder(folder);
        },
        failure -> {
          busy = false;
          error = failure.getMessage() != null
              ? failure.getMessage()
              : "Could not import OpenAPI specification.";
        });
  }
}
