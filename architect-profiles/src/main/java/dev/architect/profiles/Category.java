package dev.architect.profiles;

import java.util.Locale;

/**
 * The three kinds of check of docs/profile-definition.md Value/type and structural problems reject
 * a transaction that introduces them; semantic problems are reported and never block editing.
 * Category and severity are independent.
 */
public enum Category {
  VALUE,
  STRUCTURAL,
  SEMANTIC;

  public String jsonName() {
    return name().toLowerCase(Locale.ROOT);
  }

  public boolean blocksEdits() {
    return this != SEMANTIC;
  }
}
