package dev.architect.desktop;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.*;
import javax.swing.plaf.basic.BasicTabbedPaneUI;

/**
 * Shared tabs for documents and docked panels on every look and feel: tabs sit at the leading edge,
 * the selected tab joins its content and carries an accent line, and tabs that do not fit scroll.
 * The macOS look and feel otherwise draws tabs as a centred segmented control, which reads as a row
 * of buttons. Document tabs can opt into a close button through {@link #header}.
 */
final class DocumentTabs extends JTabbedPane {
  private static final String CLOSE = "documentTabs.close";

  DocumentTabs() {
    super(TOP, SCROLL_TAB_LAYOUT);
    addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (!SwingUtilities.isMiddleMouseButton(e)) return;
            int index = indexAtLocation(e.getX(), e.getY());
            if (index >= 0
                && getTabComponentAt(index) instanceof JComponent header
                && header.getClientProperty(CLOSE) instanceof Runnable close) close.run();
          }
        });
  }

  @Override
  public void updateUI() {
    setUI(new UI());
  }

  /**
   * A borderless "×" for a tab's header component that closes the tab's document; it only shows a
   * background while the pointer is over it.
   */
  static JButton closeButton(String tooltip, Runnable close) {
    var button =
        new JButton("×") {
          @Override
          protected void paintComponent(Graphics g) {
            if (getModel().isRollover()) {
              var g2 = (Graphics2D) g.create();
              g2.setRenderingHint(
                  RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
              g2.setColor(UI.mix(getParent().getBackground(), getForeground(), 0.18));
              g2.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6);
              g2.dispose();
            }
            super.paintComponent(g);
          }
        };
    button.setUI(new javax.swing.plaf.basic.BasicButtonUI());
    button.setBorder(BorderFactory.createEmptyBorder(0, 4, 1, 4));
    button.setContentAreaFilled(false);
    button.setBorderPainted(false);
    button.setFocusable(false);
    button.setRolloverEnabled(true);
    button.setOpaque(false);
    button.setToolTipText(tooltip);
    button.getAccessibleContext().setAccessibleName(tooltip);
    button.addActionListener(e -> close.run());
    return button;
  }

  /**
   * The header for a tab: its title, which follows {@link JTabbedPane#setTitleAt}, and a close
   * button. A middle click on the tab also closes it.
   */
  static JComponent header(JTabbedPane tabs, Component page, String tooltip, Runnable close) {
    var header = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
    header.setOpaque(false);
    header.add(
        new JLabel() {
          @Override
          public String getText() {
            int index = tabs.indexOfComponent(page);
            return index < 0 ? "" : tabs.getTitleAt(index);
          }
        });
    header.add(closeButton(tooltip, close));
    // No mouse listener here: one would take clicks from the tabbed pane, which selects tabs.
    header.putClientProperty(CLOSE, close);
    return header;
  }

  private static final class UI extends BasicTabbedPaneUI {
    private static final int ACCENT = 2;

    static Color mix(Color a, Color b, double t) {
      return new Color(
          (int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
          (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
          (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private static Color color(String key, Color fallback) {
      var c = UIManager.getColor(key);
      return c == null ? fallback : c;
    }

    private Color page() {
      return color("Panel.background", Color.WHITE);
    }

    private Color strip() {
      return mix(page(), color("Label.foreground", Color.BLACK), 0.06);
    }

    private Color line() {
      return mix(page(), color("Label.foreground", Color.BLACK), 0.18);
    }

    private Color accent() {
      return color("Component.accentColor", color("textHighlight", new Color(0x2f6fdf)));
    }

    @Override
    protected void installDefaults() {
      super.installDefaults();
      tabInsets = new Insets(5, 10, 5, 6);
      selectedTabPadInsets = new Insets(0, 0, 0, 0);
      tabAreaInsets = new Insets(0, 0, 0, 0);
      contentBorderInsets = new Insets(1, 0, 0, 0);
      tabRunOverlay = 0;
      tabPane.setOpaque(true);
      tabPane.setBackground(strip());
    }

    @Override
    protected int getTabLabelShiftX(int placement, int index, boolean selected) {
      return 0;
    }

    @Override
    protected int getTabLabelShiftY(int placement, int index, boolean selected) {
      return 0;
    }

    @Override
    protected void paintTabArea(Graphics g, int placement, int selectedIndex) {
      var area = tabAreaBounds();
      g.setColor(strip());
      g.fillRect(area.x, area.y, area.width, area.height);
      super.paintTabArea(g, placement, selectedIndex);
    }

    private Rectangle tabAreaBounds() {
      var insets = tabPane.getInsets();
      int height = calculateTabAreaHeight(TOP, runCount, maxTabHeight);
      return new Rectangle(
          insets.left, insets.top, tabPane.getWidth() - insets.left - insets.right, height);
    }

    @Override
    protected void paintTabBackground(
        Graphics g, int placement, int index, int x, int y, int w, int h, boolean selected) {
      g.setColor(selected ? page() : strip());
      g.fillRect(x, y, w, h);
    }

    @Override
    protected void paintTabBorder(
        Graphics g, int placement, int index, int x, int y, int w, int h, boolean selected) {
      g.setColor(line());
      g.drawLine(x + w - 1, y, x + w - 1, y + h - 1);
      if (selected) {
        g.setColor(accent());
        g.fillRect(x, y, w - 1, ACCENT);
      }
    }

    @Override
    protected void paintFocusIndicator(
        Graphics g,
        int placement,
        Rectangle[] rects,
        int index,
        Rectangle iconRect,
        Rectangle textRect,
        boolean selected) {}

    @Override
    protected void paintContentBorder(Graphics g, int placement, int selectedIndex) {
      var area = tabAreaBounds();
      int y = area.y + area.height;
      g.setColor(line());
      var selected =
          selectedIndex < 0 || selectedIndex >= rects.length
              ? null
              : getTabBounds(tabPane, selectedIndex);
      if (selected == null || selected.isEmpty()) {
        g.drawLine(area.x, y, area.x + area.width - 1, y);
        return;
      }
      g.drawLine(area.x, y, selected.x - 1, y);
      g.drawLine(selected.x + selected.width - 1, y, area.x + area.width - 1, y);
    }
  }
}
