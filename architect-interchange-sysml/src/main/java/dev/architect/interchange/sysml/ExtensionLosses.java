package dev.architect.interchange.sysml;

import dev.architect.interchange.Loss;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * What a KerML or SysML file does not carry of a model whose profile extends the language
 * (FIX_ARCH.md PX3): each item of a specialization the extension adds is written as the nearest
 * language kind, so its own stereotype and the values only it declares are lost. Carrying them as
 * SysML metadata is a later option (ADR 0018 follow-ups).
 */
final class ExtensionLosses {
  private ExtensionLosses() {}

  static final Set<String> LANGUAGES = Set.of(KermlProfile.NS, Sysml2Profile.ID.value());

  static List<Loss> of(Snapshot model) {
    var env = model.environment();
    var out = new ArrayList<Loss>();
    for (var item : model.items()) {
      var s = item.stereotype();
      if (LANGUAGES.contains(s.namespace())) continue;
      var base = base(env, s);
      var dropped = new TreeSet<String>();
      if (base != null)
        for (var key : item.values().keySet())
          if (env.property(base, key).isEmpty()) dropped.add(key);
      var name =
          item.values().get("name") instanceof dev.architect.model.generic.Value.Text t
              ? t.value()
              : s.name();
      out.add(
          new Loss(
              "EXTENSION_STEREOTYPE_NOT_EXPORTED",
              item.id().toString(),
              base == null ? s.name() : base.name(),
              "'"
                  + name
                  + "' is a "
                  + s
                  + (base == null ? ", which the language does not have" : " written as " + base)
                  + (dropped.isEmpty() ? "" : "; " + String.join(", ", dropped) + " not written")));
    }
    out.sort(Loss.ORDER);
    return out;
  }

  private static StereotypeId base(ProfileEnvironment env, StereotypeId s) {
    for (var a : env.linearization(s)) if (LANGUAGES.contains(a.namespace())) return a;
    return null;
  }
}
