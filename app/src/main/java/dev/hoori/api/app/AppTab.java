package dev.hoori.api.app;

import com.rethinkj.ui.App;
import com.rethinkj.ui.El;
import com.rethinkj.ui.kit.Tabs;

/** A document tab open inside HooriAPI's tab groups. */
sealed interface AppTab permits RequestTab, EnvironmentTab {

  /** Builds the tab strip descriptor (title, icon, dirty dot, busy spinner). */
  Tabs.Tab descriptor();

  /** Builds the tab's content element tree. */
  El view(AppState state, App<AppState> app);

  /** Cancels any in-flight background work owned by this tab when closed. */
  default void onClose() {
    // Tabs without in-flight work need no cleanup.
  }
}
