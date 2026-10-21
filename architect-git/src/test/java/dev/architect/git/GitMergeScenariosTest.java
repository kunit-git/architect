package dev.architect.git;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import dev.architect.validation.ModelValidator;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Branch scenarios against the real installed Git with ordinary text merges (no custom driver).
 * Each test records what Git does with format version 1 files and whether the result is a usable
 * model. Outcomes are summarized in docs/phase-1.md.
 */
class GitMergeScenariosTest {
  static final UUID ARCHIVE = Ids.of("class:Archive");
  static final UUID A = Ids.of("class:A");
  static final UUID B = Ids.of("class:B");
  static final Extensions NONE = Extensions.NONE;

  @TempDir Path temp;
  GitRepo git;
  Path model;

  @BeforeEach
  void base() throws Exception {
    git = GitRepo.init(temp.resolve("repo"));
    model = git.dir().resolve("model");
    var base =
        SampleModels.orders()
            .edit()
            .put(new UmlClass(ARCHIVE, SALES, "Archive", Visibility.PUBLIC, false, "", NONE))
            .put(new UmlClass(A, SALES, "A", Visibility.PUBLIC, false, "", NONE))
            .put(new UmlClass(B, SALES, "B", Visibility.PUBLIC, false, "", NONE))
            .build();
    try (var store = ModelStore.create(model, MODEL, "Orders")) {
      store.save(base);
    }
    git.commitAll("base");
    git.require("branch", "feature");
  }

  /** Commits an edit on a branch and returns the repository paths of that commit. */
  List<String> commitOn(String branch, UnaryOperator<ModelSnapshot> edit) throws Exception {
    git.require("checkout", "-q", branch);
    try (var store = ModelStore.open(model)) {
      store.save(edit.apply(store.snapshot()));
    }
    git.commitAll(branch + " edit");
    return git.lastCommitPaths();
  }

  GitRepo.Result mergeFeature() throws Exception {
    git.require("checkout", "-q", "main");
    return git.run("merge", "--no-edit", "feature");
  }

  GitRepo.Result rebaseFeature() throws Exception {
    git.require("checkout", "-q", "feature");
    return git.run("rebase", "main");
  }

  ModelSnapshot loadClean() {
    var load = ModelReader.load(model);
    assertEquals(List.of(), load.diagnostics(), "merged files must be canonical and parseable");
    return load.snapshot();
  }

  List<String> errorCodes(ModelSnapshot snapshot) {
    return ModelValidator.validate(snapshot).stream()
        .filter(Diagnostic::isError)
        .map(Diagnostic::code)
        .toList();
  }

  static String path(UUID id) {
    return "model/" + ModelLayout.element(id);
  }

  static Element with(ModelSnapshot m, UUID id, java.util.function.Function<Element, Element> f) {
    return f.apply(m.elements().get(id));
  }

  @Test
  void independentAdditionsMergeWithoutTouchingASharedFile() throws Exception {
    var invoice = Ids.of("class:Invoice");
    var refund = Ids.of("class:Refund");
    var refundNode = Ids.of("node:overview/Refund");
    var mainPaths =
        commitOn(
            "main",
            m ->
                m.edit()
                    .put(
                        new UmlClass(invoice, SALES, "Invoice", Visibility.PUBLIC, false, "", NONE))
                    .build());
    var featurePaths =
        commitOn(
            "feature",
            m ->
                m.edit()
                    .put(
                        new UmlClass(
                            refund, ORDERING, "Refund", Visibility.PUBLIC, false, "", NONE))
                    .put(
                        SampleModels.node(
                            refundNode, OVERVIEW, refund, 600, 40, 120, 60, Style.DEFAULT))
                    .build());
    assertEquals(List.of(path(invoice)), mainPaths, "an addition touches only its own file");
    assertEquals(2, featurePaths.size());
    assertTrue(featurePaths.stream().noneMatch(p -> p.endsWith("architect-model.json")));
    assertTrue(mergeFeature().ok());
    var merged = loadClean();
    assertTrue(merged.elements().containsKey(invoice) && merged.elements().containsKey(refund));
    assertTrue(merged.nodes().containsKey(refundNode));
    assertEquals(List.of(), errorCodes(merged));
  }

  @Test
  void renameAndDocumentationEditOfOneElementMergeCleanly() throws Exception {
    assertEquals(
        List.of(path(ORDER)),
        commitOn(
            "main",
            m -> m.edit().put(with(m, ORDER, e -> ElementEdits.renamed(e, "Bestellung"))).build()));
    commitOn(
        "feature",
        m -> m.edit().put(with(m, ORDER, e -> ElementEdits.documented(e, "Reviewed."))).build());
    assertTrue(mergeFeature().ok());
    var order = loadClean().elements().get(ORDER);
    assertEquals("Bestellung", order.label());
    assertEquals("Reviewed.", order.documentation());
  }

  @Test
  void moveAndRenameOfOneElementMergeCleanly() throws Exception {
    commitOn("main", m -> m.edit().put(with(m, ORDER, e -> ElementEdits.moved(e, SALES))).build());
    commitOn(
        "feature",
        m -> m.edit().put(with(m, ORDER, e -> ElementEdits.renamed(e, "Bestellung"))).build());
    assertTrue(mergeFeature().ok());
    var merged = loadClean();
    assertEquals(SALES, merged.elements().get(ORDER).ownerId());
    assertEquals("Bestellung", merged.elements().get(ORDER).label());
    assertEquals(List.of(), errorCodes(merged));
  }

  @Test
  void movingAPackageCommitsOneFileAndMergesWithEditsBelowIt() throws Exception {
    assertEquals(
        List.of(path(ORDERING)),
        commitOn(
            "main",
            m -> m.edit().put(with(m, ORDERING, e -> ElementEdits.moved(e, PAYMENTS))).build()));
    commitOn(
        "feature",
        m -> m.edit().put(with(m, LINE_ITEM, e -> ElementEdits.renamed(e, "Line"))).build());
    assertTrue(mergeFeature().ok());
    var merged = loadClean();
    assertEquals(PAYMENTS, merged.elements().get(ORDERING).ownerId());
    assertEquals("Line", merged.elements().get(LINE_ITEM).label());
  }

  @Test
  void editsToAdjacentFieldsConflictTextually() throws Exception {
    // Known limitation of line-based merging: name and visibility are adjacent lines.
    commitOn(
        "main",
        m -> m.edit().put(with(m, LINE_ITEM, e -> ElementEdits.renamed(e, "Line"))).build());
    commitOn(
        "feature",
        m ->
            m.edit()
                .put(
                    new UmlClass(
                        LINE_ITEM, ORDERING, "LineItem", Visibility.PACKAGE, false, "", NONE))
                .build());
    assertFalse(mergeFeature().ok());
    assertEquals(List.of(path(LINE_ITEM)), git.unmergedPaths());
    var load = ModelReader.load(model);
    assertFalse(load.writable());
    assertEquals("GIT_CONFLICT_MARKERS", load.diagnostics().getFirst().code());
  }

  @Test
  void conflictingRenamesAreReportedAndBothInputsSurvive() throws Exception {
    commitOn(
        "main", m -> m.edit().put(with(m, ORDER, e -> ElementEdits.renamed(e, "Ours"))).build());
    commitOn(
        "feature",
        m -> m.edit().put(with(m, ORDER, e -> ElementEdits.renamed(e, "Theirs"))).build());
    var merge = mergeFeature();
    assertFalse(merge.ok());
    assertTrue(merge.output().contains("CONFLICT (content)"), merge.output());
    var load = ModelReader.load(model);
    assertEquals(
        List.of("GIT_CONFLICT_MARKERS " + ModelLayout.element(ORDER)),
        load.diagnostics().stream().map(d -> d.code() + " " + d.path()).toList());
    assertThrows(ModelNotWritableException.class, () -> ModelStore.open(model));
    assertTrue(git.require("show", "feature:" + path(ORDER)).contains("\"Theirs\""));
    git.require("merge", "--abort");
    assertEquals("Ours", loadClean().elements().get(ORDER).label());
  }

  @Test
  void deleteVersusEditIsAModifyDeleteConflict() throws Exception {
    commitOn(
        "main",
        m ->
            m.edit()
                .removeElement(CUSTOMER)
                .removeElement(Ids.of("dependency:Order->Customer"))
                .removeView(Ids.of("node:customer/Customer"))
                .removeView(Ids.of("edge:customer/dependency"))
                .build());
    commitOn(
        "feature",
        m -> m.edit().put(with(m, CUSTOMER, e -> ElementEdits.renamed(e, "Kunde"))).build());
    var merge = mergeFeature();
    assertFalse(merge.ok());
    assertTrue(merge.output().contains("CONFLICT (modify/delete)"), merge.output());
    assertEquals(List.of(path(CUSTOMER)), git.unmergedPaths());
    // Git leaves the edited version in the working tree: the model is readable but the deletion
    // of its references was merged, so the user must decide; validation shows the consequence.
    var load = ModelReader.load(model);
    assertEquals(List.of(), load.diagnostics());
    assertEquals("Kunde", load.snapshot().elements().get(CUSTOMER).label());
  }

  @Test
  void movesOfDifferentViewsMergeAndOfTheSameViewConflict() throws Exception {
    var lineNode = Ids.of("node:overview/LineItem");
    commitOn("main", m -> m.edit().put(m.nodes().get(ORDER_NODE).movedTo(10, 10)).build());
    var featurePaths =
        commitOn("feature", m -> m.edit().put(m.nodes().get(lineNode).movedTo(500, 300)).build());
    assertEquals(List.of("model/" + ModelLayout.node(OVERVIEW, lineNode)), featurePaths);
    assertTrue(mergeFeature().ok());
    var merged = loadClean();
    assertEquals(Geometry.of("10"), merged.nodes().get(ORDER_NODE).x());
    assertEquals(Geometry.of("500"), merged.nodes().get(lineNode).x());

    git.require("checkout", "-q", "feature");
    git.require("merge", "-q", "main");
    commitOn("main", m -> m.edit().put(m.nodes().get(ORDER_NODE).movedTo(20, 20)).build());
    commitOn("feature", m -> m.edit().put(m.nodes().get(ORDER_NODE).movedTo(30, 30)).build());
    assertFalse(mergeFeature().ok());
    assertEquals(List.of("model/" + ModelLayout.node(OVERVIEW, ORDER_NODE)), git.unmergedPaths());
  }

  @Test
  void concurrentOrderedInsertionsMergeAndAreFlaggedForRebalancing() throws Exception {
    var number = new OrderKey("V");
    var status =
        SampleModels.orders().elements().values().stream()
            .filter(e -> e instanceof UmlAttribute a && a.name().equals("status"))
            .map(e -> ((UmlAttribute) e).order())
            .findFirst()
            .orElseThrow();
    var key = OrderKey.between(number, status);
    var ours = Ids.of("attribute:Order.currency");
    var theirs = Ids.of("attribute:Order.channel");
    commitOn("main", m -> m.edit().put(attribute(ours, key, "currency")).build());
    commitOn("feature", m -> m.edit().put(attribute(theirs, key, "channel")).build());
    assertTrue(mergeFeature().ok());
    var merged = loadClean();
    var diagnostics = ModelValidator.validate(merged);
    assertEquals(
        List.of("DUPLICATE_ORDER_KEY"), diagnostics.stream().map(Diagnostic::code).toList());
    assertFalse(diagnostics.getFirst().isError());
    var names =
        merged.children(ORDER).stream()
            .filter(e -> e instanceof UmlAttribute)
            .map(Element::label)
            .toList();
    var tie =
        ours.compareTo(theirs) < 0
            ? List.of("currency", "channel")
            : List.of("channel", "currency");
    assertEquals(List.of("number", tie.get(0), tie.get(1), "status", "total", "instances"), names);
  }

  static UmlAttribute attribute(UUID id, OrderKey key, String name) {
    return new UmlAttribute(
        id, ORDER, key, name, Visibility.PRIVATE, STRING, Multiplicity.ONE, false, null, "", NONE);
  }

  @Test
  void cleanTextMergeCanCreateAContainmentCycle() throws Exception {
    commitOn(
        "main", m -> m.edit().put(with(m, SALES, e -> ElementEdits.moved(e, PAYMENTS))).build());
    commitOn(
        "feature",
        m -> m.edit().put(with(m, PAYMENTS, e -> ElementEdits.moved(e, ORDERING))).build());
    assertTrue(mergeFeature().ok(), "Git sees two unrelated one-line edits");
    assertEquals(List.of("OWNERSHIP_CYCLE"), errorCodes(loadClean()));
  }

  @Test
  void cleanTextMergeCanCreateAnInheritanceCycle() throws Exception {
    commitOn(
        "main", m -> m.edit().put(new Generalization(Ids.of("gen:A->B"), A, B, "", NONE)).build());
    commitOn(
        "feature",
        m -> m.edit().put(new Generalization(Ids.of("gen:B->A"), B, A, "", NONE)).build());
    assertTrue(mergeFeature().ok());
    assertEquals(List.of("GENERALIZATION_CYCLE"), errorCodes(loadClean()));
  }

  @Test
  void cleanTextMergeCanLeaveADanglingReference() throws Exception {
    commitOn("main", m -> m.edit().removeElement(ARCHIVE).build());
    commitOn(
        "feature",
        m ->
            m.edit()
                .put(
                    new Dependency(
                        Ids.of("dependency:Order->Archive"), SALES, "", ORDER, ARCHIVE, "", NONE))
                .build());
    assertTrue(mergeFeature().ok());
    assertEquals(List.of("DANGLING_REFERENCE"), errorCodes(loadClean()));
  }

  @Test
  void rebaseReplaysIndependentAndCompatibleChanges() throws Exception {
    var invoice = Ids.of("class:Invoice");
    commitOn(
        "main",
        m ->
            m.edit()
                .put(new UmlClass(invoice, SALES, "Invoice", Visibility.PUBLIC, false, "", NONE))
                .put(with(m, ORDER, e -> ElementEdits.renamed(e, "Bestellung")))
                .build());
    commitOn(
        "feature",
        m ->
            m.edit().put(with(m, ORDER, e -> ElementEdits.documented(e, "From feature."))).build());
    commitOn(
        "feature",
        m -> m.edit().put(with(m, ORDERING, e -> ElementEdits.moved(e, PAYMENTS))).build());
    var rebase = rebaseFeature();
    assertTrue(rebase.ok(), rebase.output());
    var rebased = loadClean();
    assertEquals("Bestellung", rebased.elements().get(ORDER).label());
    assertEquals("From feature.", rebased.elements().get(ORDER).documentation());
    assertEquals(PAYMENTS, rebased.elements().get(ORDERING).ownerId());
    assertTrue(rebased.elements().containsKey(invoice));
    assertEquals(List.of(), errorCodes(rebased));
  }

  @Test
  void conflictingRebaseStopsAndAbortRestoresTheBranch() throws Exception {
    commitOn(
        "main", m -> m.edit().put(with(m, ORDER, e -> ElementEdits.renamed(e, "Ours"))).build());
    commitOn(
        "feature",
        m -> m.edit().put(with(m, ORDER, e -> ElementEdits.renamed(e, "Theirs"))).build());
    assertFalse(rebaseFeature().ok());
    assertFalse(ModelReader.load(model).writable());
    git.require("rebase", "--abort");
    assertEquals("Theirs", loadClean().elements().get(ORDER).label());
  }
}
