package dev.hoori.api.app;

import static com.rethinkj.ui.El.col;
import static com.rethinkj.ui.El.row;
import static com.rethinkj.ui.kit.Button.button;

import com.rethinkj.ui.El;
import com.rethinkj.ui.Style;
import com.rethinkj.ui.kit.Button;
import com.rethinkj.ui.kit.Checkbox;
import com.rethinkj.ui.kit.Symbol;
import com.rethinkj.ui.kit.TextField;
import com.rethinkj.ui.kit.Theme;
import dev.hoori.api.core.model.KeyValue;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Reusable editable list of enabled/disabled key-value pairs (query params, headers, form data). */
final class KeyValueEditor {

  private KeyValueEditor() {}

  static El view(
      String keyPrefix,
      String namePlaceholder,
      String valuePlaceholder,
      String addLabel,
      List<KeyValue> rows,
      Consumer<List<KeyValue>> onChange) {
    Theme t = Theme.CURRENT.get();
    El list = col().wFull().padding(t.space().m()).gap(t.space().s());
    for (int i = 0; i < rows.size(); i++) {
      int index = i;
      KeyValue entry = rows.get(i);
      list.child(row()
          .key(keyPrefix + "-row-" + index)
          .wFull()
          .gap(t.space().s())
          .align(Style.Align.CENTER)
          .child(Checkbox.checkbox(
                  entry.enabled(),
                  () -> onChange.accept(replace(
                      rows, index, new KeyValue(entry.name(), entry.value(), !entry.enabled()))))
              .key(keyPrefix + "-enabled-" + index))
          .child(TextField.textField(
                  entry.name(),
                  namePlaceholder,
                  next -> onChange.accept(
                      replace(rows, index, new KeyValue(next, entry.value(), entry.enabled()))))
              .key(keyPrefix + "-name-" + index)
              .grow(1))
          .child(TextField.textField(
                  entry.value(),
                  valuePlaceholder,
                  next -> onChange.accept(
                      replace(rows, index, new KeyValue(entry.name(), next, entry.enabled()))))
              .key(keyPrefix + "-value-" + index)
              .grow(2))
          .child(Button.icon(
                  Button.Variant.GHOST,
                  Symbol.DELETE,
                  "Remove row",
                  () -> onChange.accept(remove(rows, index)))
              .key(keyPrefix + "-remove-" + index)));
    }
    list.child(row()
        .wFull()
        .child(button(
                Button.Variant.SECONDARY,
                Symbol.ADD,
                addLabel,
                () -> onChange.accept(append(rows, KeyValue.of("", ""))))
            .key(keyPrefix + "-add")));
    return list.grow(1).scroll().scrollbars(t.scrollbars());
  }

  private static List<KeyValue> replace(List<KeyValue> rows, int index, KeyValue updated) {
    var next = new ArrayList<>(rows);
    next.set(index, updated);
    return List.copyOf(next);
  }

  private static List<KeyValue> remove(List<KeyValue> rows, int index) {
    var next = new ArrayList<>(rows);
    next.remove(index);
    return List.copyOf(next);
  }

  private static List<KeyValue> append(List<KeyValue> rows, KeyValue added) {
    var next = new ArrayList<KeyValue>(rows.size() + 1);
    next.addAll(rows);
    next.add(added);
    return List.copyOf(next);
  }
}
