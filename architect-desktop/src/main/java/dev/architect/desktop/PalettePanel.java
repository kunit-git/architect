package dev.architect.desktop;

import dev.architect.profiles.DiagramType;
import dev.architect.profiles.Recipe;
import java.awt.*;
import java.beans.PropertyChangeListener;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * A diagram's palette, docked at the left of the canvas: the selection tool, then one collapsible
 * section per palette group with a button per tool. The {@code shown} check-box action is shared by
 * every open diagram, so hiding the palette hides it on all of them; a hidden palette leaves a
 * narrow strip with a button that shows it again. A section's collapsed state is stored in {@link
 * UserSettings} under {@code palette.<diagram type>.<group>.collapsed}.
 */
final class PalettePanel extends JPanel {
  private final Action shown;
  private final JComponent expanded;
  private final JComponent strip;
  private final PropertyChangeListener follow = e -> apply();

  /**
   * @param type the diagram type whose tools are listed, or null for the selection tool only
   * @param select chooses the selection tool
   * @param use chooses a tool
   */
  PalettePanel(
      DiagramType type,
      Runnable select,
      Consumer<DiagramType.Tool> use,
      Action shown,
      UserSettings settings) {
    super(new BorderLayout());
    this.shown = shown;
    getAccessibleContext().setAccessibleName("Palette");
    setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, divider()));

    var content = new Content();
    var selectButton = toolButton("Select", "Select and move shapes");
    selectButton.setName("tool:select");
    selectButton.addActionListener(e -> select.run());
    content.add(selectButton);
    if (type != null)
      for (var group : type.palette()) {
        var tools = new JPanel();
        tools.setLayout(new BoxLayout(tools, BoxLayout.Y_AXIS));
        tools.setOpaque(false);
        tools.setAlignmentX(LEFT_ALIGNMENT);
        for (var t : group.tools()) {
          var b =
              toolButton(t.label(), type.recipe(t.recipe()).map(Recipe::label).orElse(t.label()));
          b.setName("tool:" + t.id());
          b.getAccessibleContext().setAccessibleName(t.label() + " tool");
          b.addActionListener(e -> use.accept(t));
          tools.add(b);
        }
        var key = "palette." + type.id() + "." + group.label() + ".collapsed";
        content.add(section(group.label(), tools, key, settings));
        content.add(tools);
      }
    content.add(Box.createVerticalGlue());
    var scroll =
        new JScrollPane(
            content,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
    scroll.setBorder(BorderFactory.createEmptyBorder());
    scroll.getVerticalScrollBar().setUnitIncrement(16);
    scroll.getViewport().setBackground(content.getBackground());

    var title = new JLabel("Palette");
    title.setFont(title.getFont().deriveFont(Font.BOLD));
    var header = new JPanel(new BorderLayout());
    header.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 2));
    header.add(title, BorderLayout.CENTER);
    header.add(flatButton("‹", "Hide palette", "palette:hide", false), BorderLayout.EAST);

    expanded = new JPanel(new BorderLayout());
    expanded.add(header, BorderLayout.NORTH);
    expanded.add(scroll, BorderLayout.CENTER);
    strip = new JPanel(new BorderLayout());
    strip.add(flatButton("›", "Show palette", "palette:show", true), BorderLayout.NORTH);
    add(expanded, BorderLayout.CENTER);
    add(strip, BorderLayout.WEST);
    apply();
  }

  @Override
  public void addNotify() {
    super.addNotify();
    shown.addPropertyChangeListener(follow);
    apply();
  }

  /** Stops following the shared action once the diagram's tab is closed. */
  @Override
  public void removeNotify() {
    shown.removePropertyChangeListener(follow);
    super.removeNotify();
  }

  boolean isExpanded() {
    return expanded.isVisible();
  }

  private void apply() {
    var on = Boolean.TRUE.equals(shown.getValue(Action.SELECTED_KEY));
    expanded.setVisible(on);
    strip.setVisible(!on);
    revalidate();
    repaint();
  }

  /** A section header that collapses or expands {@code tools}. */
  private static JComponent section(
      String label, JComponent tools, String key, UserSettings settings) {
    var header = new JButton();
    header.setName("section:" + label);
    header.setUI(new javax.swing.plaf.basic.BasicButtonUI());
    header.setContentAreaFilled(false);
    header.setFocusPainted(false);
    header.setHorizontalAlignment(SwingConstants.LEADING);
    header.setBorder(BorderFactory.createEmptyBorder(8, 6, 2, 6));
    header.setForeground(UIManager.getColor("Label.disabledForeground"));
    header.setFont(header.getFont().deriveFont(Font.BOLD));
    header.setAlignmentX(LEFT_ALIGNMENT);
    Runnable show =
        () -> {
          var open = tools.isVisible();
          header.setText((open ? "▾ " : "▸ ") + label);
          header.setToolTipText((open ? "Collapse " : "Expand ") + label);
          header.getAccessibleContext().setAccessibleName(label + " section");
          header.getAccessibleContext().setAccessibleDescription(open ? "expanded" : "collapsed");
        };
    tools.setVisible(settings.integer(key).orElse(0) == 0);
    show.run();
    header.addActionListener(
        e -> {
          tools.setVisible(!tools.isVisible());
          settings.setInteger(key, tools.isVisible() ? 0 : 1);
          show.run();
          tools.getParent().revalidate();
        });
    header.setMaximumSize(new Dimension(Integer.MAX_VALUE, header.getPreferredSize().height));
    return header;
  }

  private static JButton toolButton(String label, String tooltip) {
    var b = new JButton(label);
    b.setToolTipText(tooltip);
    b.setHorizontalAlignment(SwingConstants.LEADING);
    b.setAlignmentX(LEFT_ALIGNMENT);
    b.setMaximumSize(new Dimension(Integer.MAX_VALUE, b.getPreferredSize().height));
    return b;
  }

  /** A borderless button that shows or hides the palette on every diagram. */
  private JButton flatButton(String text, String tooltip, String name, boolean show) {
    var b =
        DocumentTabs.closeButton(
            tooltip,
            () -> {
              shown.putValue(Action.SELECTED_KEY, show);
              apply();
            });
    b.setText(text);
    b.setFont(b.getFont().deriveFont(Font.BOLD, b.getFont().getSize2D() + 4));
    b.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
    b.setName(name);
    b.getAccessibleContext().setAccessibleName(tooltip);
    return b;
  }

  private static Color divider() {
    var c = UIManager.getColor("Separator.foreground");
    return c != null ? c : Color.LIGHT_GRAY;
  }

  /** The palette's column: as wide as the viewport, so tool buttons fill it. */
  private static final class Content extends JPanel implements Scrollable {
    Content() {
      setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
      setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
      return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) {
      return 16;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) {
      return orientation == SwingConstants.VERTICAL ? r.height : r.width;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
      return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
      return false;
    }
  }
}
