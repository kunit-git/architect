package dev.architect.profiles;

/** Installed, presentation-only guidance for a language's property forms. */
@FunctionalInterface
public interface FormPresentation {
  Guidance describe(PropertyDescriptor property);

  record Guidance(boolean advanced, String description) {}

  /** File-defined properties remain visible; calculated summaries belong in Advanced. */
  static Guidance defaults(PropertyDescriptor p) {
    var description =
        switch (p.type()) {
          case ValueType.Reference r -> "Select the model element for " + p.label() + ".";
          case ValueType.Enumeration e -> "Choose " + p.label() + " from the available values.";
          case ValueType.Structure s -> "Edit the fields of " + p.label() + ".";
          case ValueType.Primitive t ->
              switch (t) {
                case BOOLEAN -> "Enable or disable " + p.label() + " for this element.";
                case INTEGER -> "Enter a whole number for " + p.label() + ".";
                case DECIMAL -> "Enter a number for " + p.label() + ".";
                case TEXT -> "Enter " + p.label() + " for this element.";
              };
        };
    return new Guidance(p.derived(), description);
  }
}
