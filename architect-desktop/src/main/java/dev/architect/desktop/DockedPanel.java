package dev.architect.desktop;

import java.awt.*;
import java.awt.event.ActionEvent;
import javax.swing.*;

/**
 * One side of a {@link JSplitPane} that the user can resize by dragging the divider and show or
 * hide through {@link #toggleAction()}. The panel's size, not the divider location, is remembered,
 * so a shown panel keeps its width or height when the window was resized while it was hidden. Size
 * and visibility are stored in {@link UserSettings} under {@code panel.<key>.size} and {@code
 * panel.<key>.visible}.
 */
final class DockedPanel {
  private final JSplitPane split;
  private final Component panel;
  private final boolean leading;
  private final String key;
  private final double defaultFraction;
  private final UserSettings settings;
  private final Action toggle;
  private int size = -1;

  /**
   * @param leading whether {@code panel} is the split's left or top component
   * @param defaultFraction the panel's initial share of the split when no size is saved
   */
  DockedPanel(
      JSplitPane split,
      boolean leading,
      String name,
      String key,
      double defaultFraction,
      UserSettings settings) {
    this.split = split;
    this.panel = leading ? split.getLeftComponent() : split.getRightComponent();
    this.leading = leading;
    this.key = key;
    this.defaultFraction = defaultFraction;
    this.settings = settings;
    toggle =
        new AbstractAction(name) {
          @Override
          public void actionPerformed(ActionEvent e) {
            setShown(!isShown());
          }
        };
    toggle.putValue(Action.SELECTED_KEY, true);
  }

  /** A check-box action that shows or hides the panel. */
  Action toggleAction() {
    return toggle;
  }

  boolean isShown() {
    return panel.isVisible();
  }

  /** Shows the panel if it is hidden, for commands that focus a view inside it. */
  void show() {
    if (!isShown()) setShown(true);
  }

  void setShown(boolean shown) {
    if (shown == isShown()) return;
    if (!shown) size = currentSize();
    panel.setVisible(shown);
    toggle.putValue(Action.SELECTED_KEY, shown);
    if (shown) applySize();
    split.revalidate();
  }

  /** Applies the saved size and visibility; call once the split has its final size. */
  void restore() {
    size = settings.integer("panel." + key + ".size").orElse(-1);
    var visible = settings.integer("panel." + key + ".visible").orElse(1) != 0;
    panel.setVisible(visible);
    toggle.putValue(Action.SELECTED_KEY, visible);
    if (visible) applySize();
  }

  void save() {
    var current = isShown() ? currentSize() : size;
    if (current > 0) settings.setInteger("panel." + key + ".size", current);
    settings.setInteger("panel." + key + ".visible", isShown() ? 1 : 0);
  }

  private int extent() {
    return split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT
        ? split.getWidth()
        : split.getHeight();
  }

  /** The inverse of {@link #applySize}, so a saved size restores the same divider location. */
  private int currentSize() {
    var location = split.getDividerLocation();
    return leading ? location : extent() - split.getDividerSize() - location;
  }

  private void applySize() {
    var extent = extent() - split.getDividerSize();
    if (extent <= 0) return;
    var wanted = size > 0 ? size : (int) Math.round(extent * defaultFraction);
    wanted = Math.max(0, Math.min(wanted, extent));
    split.setDividerLocation(leading ? wanted : extent - wanted);
  }
}
