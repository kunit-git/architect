package dev.architect.commands;

import java.util.*;

/** Renames an element or diagram. Identity and file location are unchanged. */
public record Rename(UUID id, String name) implements Command {
  public Rename {
    Objects.requireNonNull(id);
    Objects.requireNonNull(name);
  }

  @Override
  public void execute(EditContext ctx) {
    new SetProperty(id, "name", name).execute(ctx);
  }

  @Override
  public String label() {
    return "Rename to '" + name + "'";
  }
}
