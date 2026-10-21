package dev.architect.model;

/** Theme-independent explicit style; null means "use the notation default". */
public record Style(String fillColor, String lineColor, String textColor) {
  public static final Style DEFAULT = new Style(null, null, null);

  public Style {
    for (var color : new String[] {fillColor, lineColor, textColor})
      if (color != null && !color.matches("#[0-9a-f]{6}"))
        throw new IllegalArgumentException("Colors are lowercase #rrggbb: " + color);
  }
}
