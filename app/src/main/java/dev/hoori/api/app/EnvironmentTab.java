package dev.hoori.api.app;

import static com.rethinkj.ui.El.col;
import static com.rethinkj.ui.El.row;
import static com.rethinkj.ui.kit.Button.button;
import static com.rethinkj.ui.kit.Label.label;

import com.rethinkj.ui.App;
import com.rethinkj.ui.El;
import com.rethinkj.ui.Style;
import com.rethinkj.ui.kit.Badge;
import com.rethinkj.ui.kit.Button;
import com.rethinkj.ui.kit.Callout;
import com.rethinkj.ui.kit.Card;
import com.rethinkj.ui.kit.Checkbox;
import com.rethinkj.ui.kit.Divider;
import com.rethinkj.ui.kit.Label;
import com.rethinkj.ui.kit.Symbol;
import com.rethinkj.ui.kit.Tabs;
import com.rethinkj.ui.kit.TextField;
import com.rethinkj.ui.kit.Theme;
import dev.hoori.api.core.model.Environment;
import dev.hoori.api.core.model.EnvironmentVariable;
import dev.hoori.api.core.secret.Keyring;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Tab for editing an {@link Environment} and its plain or keyring-backed secret variables. */
final class EnvironmentTab implements AppTab {

  Environment draft;
  Environment saved;
  final Set<UUID> revealedSecrets = new HashSet<>();

  EnvironmentTab(Environment environment) {
    this.draft = environment;
    this.saved = environment;
  }

  UUID environmentId() {
    return draft.id();
  }

  boolean dirty() {
    return !draft.equals(saved);
  }

  void markSaved(Environment persisted) {
    this.draft = persisted;
    this.saved = persisted;
  }

  @Override
  public Tabs.Tab descriptor() {
    String title = draft.name().isBlank() ? "Environment" : draft.name();
    return new Tabs.Tab(title, true, dirty(), Symbol.KEY);
  }

  @Override
  public El view(AppState state, App<AppState> app) {
    Theme t = Theme.CURRENT.get();
    boolean keyringAvailable = state.keyring instanceof Keyring.Available;
    boolean hasSecrets = draft.variables().stream().anyMatch(EnvironmentVariable::secret);

    El header = row()
        .wFull()
        .padding(t.space().m())
        .gap(t.space().s())
        .align(Style.Align.CENTER)
        .child(label(Label.Variant.MUTED, "Environment"))
        .child(TextField.textField(
                draft.name(), "Environment name", name -> draft = draft.withName(name))
            .key("env-name")
            .w(240))
        .child(Badge.badge(
            keyringAvailable ? Badge.Kind.SUCCESS : Badge.Kind.WARNING,
            keyringAvailable ? "OS Keyring ready" : "Keyring unavailable"))
        .child(Card.spacer())
        .child(button(
                Button.Variant.PRIMARY, Symbol.SAVE, "Save", () -> state.saveEnvironmentTab(this))
            .key("save-environment"));

    El list = col().wFull().padding(t.space().m()).gap(t.space().s());
    if (!keyringAvailable && hasSecrets) {
      String detail =
          state.keyring instanceof Keyring.Unavailable u ? u.detail() : "checking system keyring";
      list.child(Callout.callout(
          Callout.Kind.WARNING,
          "OS Keyring unavailable",
          "Secret variable values are never written to environments.json and will stay"
              + " session-only ("
              + detail
              + ")."));
    }

    var vars = draft.variables();
    for (int i = 0; i < vars.size(); i++) {
      int index = i;
      EnvironmentVariable variable = vars.get(i);
      El valueField;
      if (variable.secret()) {
        boolean revealed = revealedSecrets.contains(variable.id());
        valueField = TextField.revealable(
                TextField.passwordField(
                        variable.value(),
                        "Secret value (stored in OS keyring)",
                        value -> updateVariable(index, variable.withValue(value)))
                    .key("env-var-value-" + index),
                revealed,
                () -> toggleReveal(variable.id()))
            .grow(2);
      } else {
        valueField = TextField.textField(
                variable.value(),
                "Value",
                value -> updateVariable(index, variable.withValue(value)))
            .key("env-var-value-" + index)
            .grow(2);
      }

      list.child(row()
          .key("env-var-row-" + index)
          .wFull()
          .gap(t.space().s())
          .align(Style.Align.CENTER)
          .child(Checkbox.checkbox(
                  variable.enabled(),
                  () -> updateVariable(index, variable.withEnabled(!variable.enabled())))
              .key("env-var-enabled-" + index))
          .child(TextField.textField(
                  variable.name(),
                  "Variable name",
                  name -> updateVariable(index, variable.withName(name)))
              .key("env-var-name-" + index)
              .grow(1))
          .child(valueField)
          .child(Button.toggleIcon(
                  variable.secret() ? Symbol.LOCK_CLOSED : Symbol.LOCK_OPEN,
                  variable.secret() ? "Secret (OS keyring)" : "Mark as secret",
                  variable.secret(),
                  secret -> {
                    if (!secret) {
                      revealedSecrets.remove(variable.id());
                    }
                    updateVariable(index, variable.withSecret(secret));
                  })
              .key("env-var-secret-" + index))
          .child(Button.icon(
                  Button.Variant.GHOST,
                  Symbol.DELETE,
                  "Remove variable",
                  () -> removeVariable(index))
              .key("env-var-remove-" + index)));
    }

    list.child(row()
        .wFull()
        .gap(t.space().s())
        .child(
            button(Button.Variant.SECONDARY, Symbol.ADD, "Add Variable", () -> addVariable(false))
                .key("env-var-add"))
        .child(button(
                Button.Variant.SECONDARY, Symbol.LOCK_CLOSED, "Add Secret", () -> addVariable(true))
            .key("env-var-add-secret")));

    return col()
        .wFull()
        .hFull()
        .child(header)
        .child(Divider.divider())
        .child(list.grow(1).scroll().scrollbars(t.scrollbars()));
  }

  private void updateVariable(int index, EnvironmentVariable updated) {
    var next = new ArrayList<>(draft.variables());
    next.set(index, updated);
    draft = draft.withVariables(next);
  }

  private void removeVariable(int index) {
    var next = new ArrayList<>(draft.variables());
    EnvironmentVariable removed = next.remove(index);
    revealedSecrets.remove(removed.id());
    draft = draft.withVariables(next);
  }

  private void addVariable(boolean secret) {
    var next = new ArrayList<>(draft.variables());
    next.add(secret ? EnvironmentVariable.secret("", "") : EnvironmentVariable.plain("", ""));
    draft = draft.withVariables(next);
  }

  private void toggleReveal(UUID id) {
    if (!revealedSecrets.add(id)) {
      revealedSecrets.remove(id);
    }
  }
}
