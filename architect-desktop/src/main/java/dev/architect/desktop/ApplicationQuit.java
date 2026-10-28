package dev.architect.desktop;

import java.awt.Desktop;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Application-menu Quit checks every model window. All calls run on the event dispatch thread. */
final class ApplicationQuit {
  private record Closing(BooleanSupplier prepare, Runnable close) {}

  private static final Map<Window, Closing> WINDOWS = new LinkedHashMap<>();

  private ApplicationQuit() {}

  static void register(Window window, BooleanSupplier prepare, Runnable close) {
    WINDOWS.put(window, new Closing(prepare, close));
    window.addWindowListener(
        new WindowAdapter() {
          @Override
          public void windowClosed(WindowEvent e) {
            WINDOWS.remove(window);
          }
        });
    if (Desktop.isDesktopSupported()
        && Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_HANDLER))
      Desktop.getDesktop()
          .setQuitHandler(
              (event, response) -> {
                if (prepareQuit()) response.performQuit();
                else response.cancelQuit();
              });
  }

  static boolean prepareQuit() {
    // Closing a window can remove it from the registry while the remaining windows are checked.
    for (var entry : new LinkedHashMap<>(WINDOWS).entrySet()) {
      if (!entry.getKey().isDisplayable()) continue;
      var closing = entry.getValue();
      if (!closing.prepare().getAsBoolean()) return false;
      closing.close().run();
    }
    return true;
  }
}
