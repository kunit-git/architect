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
 * OMG XMI 2.5.1 of UML 2.5.1 for models of the bundled UML profile and of profiles that extend it
 * (ADR 0008 §6, docs/uml-design.md, FIX_ARCH.md PX3): {@link XmiWriter} exports, {@link XmiReader}
 * plans imports. A model of an extension is exported as plain UML ({@link UmlProjection}), with a
 * loss for every extension stereotype, value and diagram the file does not carry. The composition
 * root lists it in the application's {@link dev.architect.interchange.FormatCatalog}.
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

  /** Models whose profile is the bundled UML profile or depends on it. */
  @Override
  public boolean supports(ProfileEnvironment environment) {
    return environment.packages().stream().anyMatch(p -> p.id().equals(UmlProfile.ID));
  }

  /** A package or the model root. */
  @Override
  public boolean acceptsImport(Snapshot model, UUID target) {
    return model
        .item(target)
        .map(i -> UmlProjection.base(model.environment(), i.stereotype()))
        .map(base -> base != null && Kinds.CONTAINERS.contains(base.name()))
        .orElse(false);
  }

  @Override
  public Export export(Snapshot model) {
    requireSupported(model);
    var projected = UmlProjection.of(model);
    var export = XmiWriter.write(projected.model());
    if (projected.losses().isEmpty()) return export;
    var report = new java.util.ArrayList<>(export.report());
    report.addAll(projected.losses());
    report.sort(dev.architect.interchange.Loss.ORDER);
    return new Export(export.content(), export.binary(), report);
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
          "XMI of UML needs a model of the UML profile or of a profile that extends it, not "
              + model.environment().root().id());
  }
}
