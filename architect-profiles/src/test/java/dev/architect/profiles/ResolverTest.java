package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Value;
import dev.architect.model.json.StrictJson;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Dependency lock resolution (PLAN_PROFILE.md §4.3, §6.2; ADR 0013 §2, ADR 0015): exact versions,
 * one version per namespace, conflicts and cycles reported, a derived profile specializing its
 * base's stereotypes, references limited to the dependency closure, and a lock that pins every
 * package by digest and is verified offline.
 */
class ResolverTest {
  private static Pkg base(String version) {
    return new Pkg("com.example.base")
        .version(version)
        .model()
        .file(
            "stereotypes/named.json",
            "{'id': 'Named', 'label': 'Named', 'abstract': true, 'properties': [{'key': 'name', 'label': 'Name', 'type': 'text', 'multiplicity': '1'}]}");
  }

  private static Pkg derived() {
    return new Pkg("com.example.derived")
        .dependsOn("com.example.base", "1.0.0")
        .root("Model")
        .file(
            "stereotypes/model.json",
            "{'id': 'Model', 'label': 'Model', 'specializes': ['com.example.base:Named'], 'contains': [{'role': 'items', 'targets': ['Thing']}]}")
        .file(
            "stereotypes/thing.json",
            "{'id': 'Thing', 'label': 'Thing', 'specializes': ['com.example.base:Named'], 'properties': [{'key': 'name', 'label': 'Name', 'type': 'text', 'multiplicity': '1', 'default': 'thing'}]}");
  }

  @Test
  void aDerivedProfileResolvesItsBaseAndSpecializesItsStereotypes() {
    var base = base("1.0.0").build();
    var newer = base("1.1.0").build();
    var root = derived().build();
    var resolution = Resolver.resolve(root, Repository.of(List.of(newer, base)));
    assertTrue(resolution.ok(), resolution.problems()::toString);
    assertEquals(
        List.of(base, root), resolution.packages(), "dependencies first; 1.0.0, not the newest");
    var lock = resolution.lock();
    assertEquals(new ProfileId("com.example.derived"), lock.root());
    assertEquals(
        List.of("com.example.base@1.0.0", "com.example.derived@1.0.0"),
        lock.packages().stream().map(p -> p.id() + "@" + p.version()).toList());
    assertEquals(base.digest(), lock.packages().getFirst().digest());

    var env = Compiler.compile(resolution, Capabilities.none()).environment();
    assertNotNull(env);
    var thing = sid("com.example.derived:Thing");
    assertTrue(env.isA(thing, sid("com.example.base:Named")));
    assertEquals(
        "thing", ((Value.Text) env.property(thing, "name").orElseThrow().defaultValue()).value());
    assertEquals(lock.digest(), env.digest());
  }

  @Test
  void theLockRoundTripsCanonicallyAndIsVerifiedOffline() throws Exception {
    var base = base("1.0.0").build();
    var root = derived().build();
    var lock = Resolver.resolve(root, Repository.of(List.of(base))).lock();
    var bytes = lock.bytes();
    var read = ProfileLock.fromJson(StrictJson.parse(bytes), "profiles/lock.json");
    assertEquals(List.of(), read.problems());
    assertEquals(lock, read.lock());
    assertArrayEquals(bytes, read.lock().bytes());

    var verified = Resolver.verify(lock, Repository.of(List.of(base, root)));
    assertTrue(verified.ok(), verified.problems()::toString);
    assertEquals(List.of(base, root), verified.packages());

    // An installation with a different package under the same version is refused, not substituted.
    var changed =
        base("1.0.0").file("stereotypes/extra.json", "{'id': 'Extra', 'label': 'Extra'}").build();
    assertNotEquals(base.digest(), changed.digest());
    assertEquals(
        List.of("DIGEST_MISMATCH com.example.base@1.0.0"),
        errors(Resolver.verify(lock, Repository.of(List.of(changed, root))).problems()));
    assertEquals(
        List.of("MISSING_PACKAGE com.example.base@1.0.0"),
        errors(Resolver.verify(lock, Repository.of(List.of(root))).problems()));
    var tampered =
        new ProfileLock(
            lock.root(), lock.packages(), List.of(new ProfileManifest.CapabilityRef("x", 1)));
    assertEquals(
        List.of("LOCK_INCONSISTENT com.example.derived"),
        errors(Resolver.verify(tampered, Repository.of(List.of(base, root))).problems()));
  }

  @Test
  void missingConflictingAndCyclicDependenciesAreReported() {
    var root = derived().build();
    assertEquals(
        List.of("MISSING_DEPENDENCY com.example.derived@1.0.0/profile.json#/dependencies/0"),
        errors(Resolver.resolve(root, Repository.of(List.of(base("2.0.0").build()))).problems()));

    var middle =
        new Pkg("com.example.middle")
            .dependsOn("com.example.base", "1.1.0")
            .root("Model")
            .model()
            .build();
    var top =
        new Pkg("com.example.top")
            .dependsOn("com.example.base", "1.0.0")
            .dependsOn("com.example.middle", "1.0.0")
            .model()
            .build();
    var conflict =
        Resolver.resolve(
            top, Repository.of(List.of(base("1.0.0").build(), base("1.1.0").build(), middle)));
    assertEquals(
        List.of("DEPENDENCY_CONFLICT com.example.middle@1.0.0/profile.json#/dependencies/0"),
        errors(conflict.problems()));
    assertTrue(
        conflict
            .problems()
            .getFirst()
            .message()
            .contains("com.example.top@1.0.0 requires com.example.base@1.0.0"));

    var a = new Pkg("com.example.a").dependsOn("com.example.b", "1.0.0").model().build();
    var b = new Pkg("com.example.b").dependsOn("com.example.a", "1.0.0").model().build();
    var cycle = Resolver.resolve(a, Repository.of(List.of(b)));
    assertEquals(
        List.of("DEPENDENCY_CYCLE com.example.a@1.0.0/profile.json#/dependencies"),
        errors(cycle.problems()));
    assertTrue(
        cycle
            .problems()
            .getFirst()
            .message()
            .contains("com.example.a -> com.example.b -> com.example.a"));
  }

  @Test
  void referencesStayInsideTheDependencyClosure() {
    var base = base("1.0.0").build();
    var sibling =
        new Pkg("com.example.sibling")
            .model()
            .file("stereotypes/s.json", "{'id': 'S', 'label': 'S'}")
            .build();
    var root =
        new Pkg("com.example.root")
            .dependsOn("com.example.base", "1.0.0")
            .model()
            .file(
                "stereotypes/x.json",
                "{'id': 'X', 'label': 'X', 'specializes': ['com.example.sibling:S']}")
            .build();
    assertEquals(
        List.of("UNKNOWN_STEREOTYPE com.example.root@1.0.0/stereotypes/x.json#/specializes/0"),
        errors(compile(root, base, sibling).problems()),
        "a package that is not a dependency is not part of the environment at all");

    // Through a dependency, only that dependency's own closure is visible.
    var lower = new Pkg("com.example.lower").model().build();
    var upper =
        new Pkg("com.example.upper")
            .dependsOn("com.example.lower", "1.0.0")
            .dependsOn("com.example.peer", "1.0.0")
            .model()
            .build();
    var peer =
        new Pkg("com.example.peer")
            .model()
            .file(
                "stereotypes/p.json",
                "{'id': 'P', 'label': 'P', 'specializes': ['com.example.lower:Model']}")
            .build();
    assertEquals(
        List.of("NOT_IN_CLOSURE com.example.peer@1.0.0/stereotypes/p.json#/specializes/0"),
        errors(compile(upper, lower, peer).problems()));
  }

  @Test
  void theReservedNamespaceIsForBundledProfiles() {
    var custom = ProfilePackage.of(new Pkg("org.architect.fake").model().bytes(), false, "fake");
    assertEquals(
        List.of("RESERVED_NAMESPACE org.architect.fake@1.0.0/profile.json#/id"),
        errors(custom.problems()));
    assertTrue(new Pkg("org.architect.fake").model().bundled().build().bundled());
  }
}
