package dev.architect.cli;

import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.interchange.Formats;
import dev.architect.interchange.uml.UmlXmi;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.sysml1.Sysml1Profile;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.Capabilities;
import java.util.Map;

/**
 * The composition root of profile support (ADR 0014 §3): the bundled language profiles, the
 * capabilities behind them and their standard-file adapters, installed once for every client of
 * this process (headless commands, the desktop and MCP servers). Generic modules never name a
 * language module; only this class does.
 */
final class Installation {
  static final ProfileRuntime RUNTIME = install();

  private Installation() {}

  private static ProfileRuntime install() {
    var runtime =
        new ProfileRuntime(
            Sysml2Profile.install(
                KermlProfile.install(
                    Sysml1Profile.install(UmlProfile.install(Capabilities.none())))),
            Map.of(),
            UmlProfile.install(Layouts.standard()));
    ProfileRuntime.install(runtime);
    var formats = new java.util.ArrayList<dev.architect.interchange.ModelFormat>();
    formats.add(UmlXmi.INSTANCE);
    formats.addAll(dev.architect.interchange.sysml.TextFormat.ALL);
    formats.add(dev.architect.interchange.sysml.KparFormat.INSTANCE);
    formats.addAll(dev.architect.interchange.sysml.XmiFormat.ALL);
    Formats.install(formats);
    return runtime;
  }
}
