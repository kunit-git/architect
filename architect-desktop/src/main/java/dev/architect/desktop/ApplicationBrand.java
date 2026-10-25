package dev.architect.desktop;

import java.awt.*;
import java.awt.image.BaseMultiResolutionImage;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;

/** Bundled application identity. Loading these resources requires no network or SVG library. */
final class ApplicationBrand {
  private ApplicationBrand() {}

  static void applyTo(Window window) {
    var icons = Icons.IMAGES;
    window.setIconImages(icons);
    try {
      if (Taskbar.isTaskbarSupported()) {
        var taskbar = Taskbar.getTaskbar();
        if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) taskbar.setIconImage(icons.getLast());
      }
    } catch (UnsupportedOperationException | SecurityException e) {
      // Some window managers deny taskbar customization; the window icons still apply.
    }
  }

  static Icon logo() {
    return new Icon() {
      @Override
      public int getIconWidth() {
        return 340;
      }

      @Override
      public int getIconHeight() {
        return 80;
      }

      @Override
      public void paintIcon(Component c, Graphics graphics, int x, int y) {
        var background = c.getBackground();
        boolean dark =
            background != null
                && (background.getRed() * 299
                        + background.getGreen() * 587
                        + background.getBlue() * 114)
                    < 128000;
        var g = (Graphics2D) graphics.create();
        try {
          g.setRenderingHint(
              RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
          g.drawImage(dark ? Logos.LIGHT : Logos.DARK, x, y, getIconWidth(), getIconHeight(), c);
        } finally {
          g.dispose();
        }
      }
    };
  }

  private static BufferedImage read(String name) {
    try (var stream = ApplicationBrand.class.getResourceAsStream("brand/" + name + ".png")) {
      if (stream == null) throw new IllegalStateException("Missing application artwork: " + name);
      var image = ImageIO.read(stream);
      if (image == null) throw new IllegalStateException("Invalid application artwork: " + name);
      return image;
    } catch (IOException e) {
      throw new IllegalStateException("Could not load application artwork: " + name, e);
    }
  }

  private static final class Icons {
    static final List<Image> IMAGES =
        List.of(16, 24, 32, 48, 64, 128, 256, 512).stream()
            .<Image>map(size -> read("architect-icon-" + size))
            .toList();
  }

  private static final class Logos {
    static final Image DARK =
        new BaseMultiResolutionImage(read("architect-logo"), read("architect-logo@2x"));
    static final Image LIGHT =
        new BaseMultiResolutionImage(read("architect-logo-light"), read("architect-logo-light@2x"));
  }
}
