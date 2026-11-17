package dev.architect.cli;

import dev.architect.application.ApplicationRuntime;
import dev.architect.interchange.FormatCatalog;
import dev.architect.interchange.uml.UmlXmi;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.sysml1.Sysml1Profile;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.Capabilities;

/**
 * The composition root of profile support (ADR 0014 §3): the bundled language profiles, the
 * capabilities behind them and their standard-file adapters, built into one {@link
 * ApplicationRuntime} that is passed to every client of this process (headless commands, the
 * desktop and MCP servers). Generic modules never name a language module; only this class does.
 */
final class Installation {
  static final ApplicationRuntime RUNTIME = install();

  private Installation() {}

  private static ApplicationRuntime install() {
    var formats = new java.util.ArrayList<dev.architect.interchange.ModelFormat>();
    formats.add(UmlXmi.INSTANCE);
    formats.addAll(dev.architect.interchange.sysml.TextFormat.ALL);
    formats.add(dev.architect.interchange.sysml.KparFormat.INSTANCE);
    formats.addAll(dev.architect.interchange.sysml.XmiFormat.ALL);
    var capabilities =
        Capabilities.builder()
            .add(UmlProfile.MODULE)
            .add(Sysml1Profile.MODULE)
            .add(KermlProfile.MODULE)
            .add(Sysml2Profile.MODULE)
            .build();
    return new ApplicationRuntime(capabilities, new FormatCatalog(formats));
  }
}
