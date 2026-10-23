package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Package import and merge rules (ADR 0008 §7). */
class PackageValidationTest {
  private static final Extensions NONE = Extensions.NONE;
  private static final Visibility PUBLIC = Visibility.PUBLIC;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).toList();
  }

  private static PackageImport packageImport(UUID owner, UUID target) {
    return new PackageImport(UUID.randomUUID(), owner, target, PUBLIC, "", NONE);
  }

  private static PackageMerge merge(UUID owner, UUID target) {
    return new PackageMerge(UUID.randomUUID(), owner, target, "", NONE);
  }

  @Test
  void theSampleHasNoPackageFindings() {
    assertEquals(List.of(), ModelValidator.validate(ShopModel.snapshot()));
  }

  @Test
  void referencesAndOwnersOfImportsAndMergesAreStructural() {
    var findings = validate(b -> b.put(packageImport(DOMAIN, ORDER)));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(List.of("INVALID_REFERENCE_KIND"), codes(b -> b.put(merge(DOMAIN, MODEL))));
    assertEquals(List.of("INVALID_OWNER_KIND"), codes(b -> b.put(merge(ORDER, DOMAIN))));
    assertEquals(
        List.of("DANGLING_REFERENCE"), codes(b -> b.put(packageImport(DOMAIN, UUID.randomUUID()))));
  }

  @Test
  void redundantImportsAreWarnings() {
    var nested = UUID.randomUUID();
    var self = packageImport(DOMAIN, DOMAIN);
    var enclosing = packageImport(nested, DOMAIN);
    var twice = packageImport(COMPONENTS, INTERFACES);
    var findings =
        validate(
            b ->
                b.put(new UmlPackage(nested, DOMAIN, "Pricing", PUBLIC, "", NONE))
                    .put(self)
                    .put(enclosing)
                    .put(twice));
    assertEquals(
        List.of("REDUNDANT_PACKAGE_IMPORT", "REDUNDANT_PACKAGE_IMPORT", "REDUNDANT_PACKAGE_IMPORT"),
        findings.stream().map(Diagnostic::code).toList());
    assertTrue(findings.stream().allMatch(d -> d.severity() == Severity.WARNING));
    assertTrue(findings.stream().noneMatch(ModelValidator::isStructural));
    var messages = findings.stream().map(Diagnostic::message).toList();
    assertTrue(messages.contains("'Domain' imports itself"), messages.toString());
    assertTrue(
        messages.contains(
            "'Pricing' imports 'Domain', which encloses it, so its names are already visible"),
        messages.toString());
    assertTrue(
        messages.contains("'Components' imports 'Interfaces' more than once"), messages.toString());
    // An import and an access of the same package are one too many; importing a nested package
    // is not redundant.
    assertEquals(
        List.of("REDUNDANT_PACKAGE_IMPORT"),
        codes(
            b ->
                b.put(
                    new PackageImport(
                        UUID.randomUUID(), INTERFACES, DOMAIN, Visibility.PRIVATE, "", NONE))));
    assertEquals(
        List.of(),
        codes(
            b ->
                b.put(new UmlPackage(nested, DOMAIN, "Pricing", PUBLIC, "", NONE))
                    .put(packageImport(DOMAIN, nested))));
  }

  @Test
  void mergeCyclesAndMergesAlongContainmentAreErrors() {
    var findings = validate(b -> b.put(merge(DOMAIN, INTERFACES)).put(merge(INTERFACES, DOMAIN)));
    assertEquals(List.of("PACKAGE_MERGE_CYCLE"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.ERROR, findings.getFirst().severity());
    assertFalse(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(List.of("PACKAGE_MERGE_CYCLE"), codes(b -> b.put(merge(DOMAIN, DOMAIN))));

    var nested = UUID.randomUUID();
    var inner = new UmlPackage(nested, DOMAIN, "Pricing", PUBLIC, "", NONE);
    var up = validate(b -> b.put(inner).put(merge(nested, DOMAIN)));
    assertEquals(List.of("INVALID_PACKAGE_MERGE"), up.stream().map(Diagnostic::code).toList());
    assertTrue(up.getFirst().message().contains("which contains it"), up.getFirst().message());
    var down = validate(b -> b.put(inner).put(merge(DOMAIN, nested)));
    assertEquals(List.of("INVALID_PACKAGE_MERGE"), down.stream().map(Diagnostic::code).toList());
    assertTrue(down.getFirst().message().contains("which it contains"), down.getFirst().message());
    // Merging an unrelated package, once, is fine.
    assertEquals(List.of(), codes(b -> b.put(merge(REQUIREMENTS, DOMAIN))));
  }

  @Test
  void containmentChecksSurviveOwnershipCycles() {
    var a = UUID.randomUUID();
    var c = UUID.randomUUID();
    var findings =
        codes(
            b ->
                b.put(new UmlPackage(a, c, "A", PUBLIC, "", NONE))
                    .put(new UmlPackage(c, a, "C", PUBLIC, "", NONE))
                    .put(merge(a, DOMAIN))
                    .put(packageImport(c, DOMAIN)));
    assertTrue(findings.contains("OWNERSHIP_CYCLE"), findings.toString());
  }
}
