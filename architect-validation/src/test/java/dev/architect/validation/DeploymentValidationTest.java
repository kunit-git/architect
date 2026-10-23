package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Deployment rules (ADR 0008 §8). */
class DeploymentValidationTest {
  private static final Extensions NONE = Extensions.NONE;
  private static final Visibility PUBLIC = Visibility.PUBLIC;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).toList();
  }

  private static Deployment deployment(UUID target, UUID artifact) {
    return new Deployment(UUID.randomUUID(), target, artifact, "", NONE);
  }

  private static Manifestation manifestation(UUID artifact, UUID element) {
    return new Manifestation(UUID.randomUUID(), artifact, element, "", NONE);
  }

  @Test
  void theSampleHasNoDeploymentFindings() {
    assertEquals(List.of(), ModelValidator.validate(ShopModel.snapshot()));
  }

  @Test
  void ownersAndEndsAreStructural() {
    var findings = validate(b -> b.put(deployment(JVM, SHOP)));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(
        List.of("INVALID_OWNER_KIND"), codes(b -> b.put(deployment(DEPLOYMENT, SHOP_JAR))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"), codes(b -> b.put(manifestation(SHOP_JAR, CUSTOMER))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(b -> b.put(new UmlArtifact(UUID.randomUUID(), JVM, "x.jar", PUBLIC, "", "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(
            b ->
                b.put(
                    new CommunicationPath(
                        UUID.randomUUID(), DEPLOYMENT, "", JVM, SHOP_JAR, "", NONE))));
    assertEquals(
        List.of("DANGLING_REFERENCE"), codes(b -> b.put(deployment(JVM, UUID.randomUUID()))));
    // Nodes nest in any deployment target.
    assertEquals(
        List.of(),
        codes(b -> b.put(new UmlNode(UUID.randomUUID(), JVM, "Sidecar", PUBLIC, false, "", NONE))));
  }

  @Test
  void repeatedDeploymentsAndManifestationsAreWarnings() {
    var findings =
        validate(
            b ->
                b.put(deployment(JVM, SHOP_JAR))
                    .put(manifestation(SHOP_JAR, SHOP))
                    .put(deployment(DATABASE_SERVER, SHOP_JAR))
                    .put(manifestation(SHOP_JAR, ORDER)));
    assertEquals(
        List.of("REDUNDANT_DEPLOYMENT", "REDUNDANT_MANIFESTATION"),
        findings.stream().map(Diagnostic::code).sorted().toList());
    assertTrue(findings.stream().allMatch(d -> d.severity() == Severity.WARNING));
    assertTrue(findings.stream().noneMatch(ModelValidator::isStructural));
    var messages = findings.stream().map(Diagnostic::message).toList();
    assertTrue(
        messages.contains("'shop.jar' is deployed to 'JVM' more than once"), messages.toString());
    assertTrue(
        messages.contains("'shop.jar' manifests 'Shop' more than once"), messages.toString());
  }
}
