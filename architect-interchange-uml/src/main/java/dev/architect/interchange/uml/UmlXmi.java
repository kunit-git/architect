package dev.architect.interchange.uml;

import dev.architect.interchange.Export;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.ModelFormat;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * OMG XMI 2.5.1 of UML 2.5.1 for models of the bundled UML profile (ADR 0008 §6, PLAN_PROFILE.md
 * §10): {@link XmiWriter} exports, {@link XmiReader} plans imports. The composition root installs
 * it with {@link dev.architect.interchange.Formats#install}.
 */
public final class UmlXmi implements ModelFormat {
  public static final String ID = "uml-xmi";
  public static final UmlXmi INSTANCE = new UmlXmi();

  private UmlXmi() {}

  @Override
  public String id() {
    return ID;
  }

  @Override
  public String label() {
    return "XMI 2.5.1 (UML 2.5.1)";
  }

  @Override
  public String extension() {
    return "xmi";
  }

  /** Models whose profile is the bundled UML profile. */
  @Override
  public boolean supports(ProfileEnvironment environment) {
    return environment.root().id().equals(UmlProfile.ID);
  }

  /** A package or the model root. */
  @Override
  public boolean acceptsImport(Snapshot model, UUID target) {
    return model
        .item(target)
        .map(i -> Kinds.CONTAINERS.contains(i.stereotype().name()))
        .orElse(false);
  }

  @Override
  public Export export(Snapshot model) {
    requireSupported(model);
    return XmiWriter.write(model);
  }

  @Override
  public ImportPlan plan(
      Snapshot model, UUID targetId, byte[] bytes, String source, Supplier<UUID> ids)
      throws XmiException {
    requireSupported(model);
    return XmiReader.plan(model, targetId, bytes, source, ids);
  }

  private void requireSupported(Snapshot model) {
    if (!supports(model.environment()))
      throw new IllegalArgumentException(
          "XMI of UML needs a model of the UML profile, not " + model.environment().root().id());
  }
}
