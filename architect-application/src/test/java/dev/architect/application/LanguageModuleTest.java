package dev.architect.application;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.profile.SceneLayout;
import dev.architect.model.Diagnostic;
import dev.architect.profiles.*;
import dev.architect.profiles.ProfileManifest.CapabilityRef;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Installing a language (FIX_ARCH.md A2, P3): one {@link LanguageModule} contributes a language's
 * services, here a constraint check and a scene layout, and one line of the composition installs
 * it; the compiler finds the layout, validation runs the check and the runtime draws with the
 * layout, with no change to {@link Capabilities}.
 */
class LanguageModuleTest {
  static final CapabilityRef CHECK = new CapabilityRef("test.language.check", 1);
  static final CapabilityRef LAYOUT = new CapabilityRef("test.language.layout", 1);

  static final ConstraintCheck NO_TEAM_WITHOUT_MAIL =
      (env, model, item, constraint) ->
          item.get("email").isPresent()
              ? List.of()
              : List.of(
                  new Finding(
                      constraint.category(),
                      Diagnostic.warning(constraint.code(), "", "no e-mail", item.id())));

  static final SceneLayout STORED = SceneLayout.FREE::arrange;

  /** The test language: one check and one layout. */
  static final LanguageModule MODULE =
      b ->
          b.register(CHECK, ConstraintCheck.class, NO_TEAM_WITHOUT_MAIL)
              .register(LAYOUT, LayoutService.class, STORED);

  @Test
  void oneModuleInstallsALanguagesCheckAndLayout() {
    var capabilities = Capabilities.builder().add(MODULE).build();
    var env =
        TestProfiles.services(
            files -> {
              files.put(
                  ProfileManifest.FILE,
                  files
                      .get(ProfileManifest.FILE)
                      .replace(
                          "\"rootStereotype\"",
                          "\"capabilities\": [{\"id\": \"test.language.check\", \"version\": 1},"
                              + " {\"id\": \"test.language.layout\", \"version\": 1}],\n"
                              + "  \"rootStereotype\"")
                      .replace(
                          "\"rules/service-on-call.json\",",
                          "\"rules/service-on-call.json\", \"rules/mail.json\","));
              files.put(
                  "rules/mail.json",
                  """
                  {"code": "TEAM_MAIL", "category": "semantic", "severity": "warning",
                   "targets": ["Team"], "capability": "test.language.check",
                   "message": "no e-mail"}
                  """);
              files.put(
                  "diagrams/service-map.json",
                  files
                      .get("diagrams/service-map.json")
                      .replace("\"layout\": \"free\"", "\"layout\": \"test.language.layout\""));
              return files;
            },
            capabilities);
    var model = ServicesModel.build(env);
    var codes =
        new Validation(env)
            .check(model).stream()
                .map(f -> f.diagnostic().code())
                .filter("TEAM_MAIL"::equals)
                .count();
    assertEquals(1, codes, "the platform team has no e-mail");
    var runtime = new ApplicationRuntime(capabilities);
    assertSame(STORED, runtime.layouts().find(LAYOUT.id()).orElseThrow());
    var scene =
        dev.architect.diagrams.profile.ProfileScene.of(model, ServicesModel.MAP, runtime.layouts());
    assertEquals(List.of(), scene.problems());
  }
}
