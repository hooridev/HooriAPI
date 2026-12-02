package dev.hoori.api.app;

import static com.rethinkj.ui.kit.Button.button;

import com.rethinkj.ui.El;
import com.rethinkj.ui.kit.Button;
import com.rethinkj.ui.kit.Dialog;
import com.rethinkj.ui.kit.TextField;
import java.util.List;
import java.util.function.Consumer;

/** Modal dialog asking for a single non-blank name (folder, request, or environment). */
final class NameDialog {

  private final String title;
  private final String placeholder;
  private final String confirmLabel;
  private final Consumer<String> onConfirm;
  String value;

  NameDialog(
      String title,
      String placeholder,
      String initialValue,
      String confirmLabel,
      Consumer<String> onConfirm) {
    this.title = title;
    this.placeholder = placeholder;
    this.value = initialValue == null ? "" : initialValue;
    this.confirmLabel = confirmLabel;
    this.onConfirm = onConfirm;
  }

  El view(Runnable onClose) {
    boolean valid = !value.isBlank();
    El field = TextField.textField(value, placeholder, next -> value = next)
        .key("name-dialog-input")
        .w(320);
    El confirm = button(
            Button.Variant.PRIMARY,
            confirmLabel,
            valid
                ? () -> {
                  String trimmed = value.trim();
                  onClose.run();
                  onConfirm.accept(trimmed);
                }
                : null)
        .key("name-dialog-confirm");
    El cancel = button(Button.Variant.SECONDARY, "Cancel", onClose);
    return Dialog.dialog(title, field, List.of(cancel, confirm), confirm, onClose);
  }
}
