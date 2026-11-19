package dev.architect.git;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.git.RepositoryStatus.FileStatus;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A project's status in its repository (docs/projects.md): changes grouped by model folder, the
 * project's own files and files outside the project, for a project at the root of its repository
 * and one inside a larger repository; a model folder with a repository of its own; and the merge
 * driver attributes for a whole project.
 */
class ProjectStatusTest {
  @TempDir Path temp;
  GitRepo repo;
  final Snapshot base = ServicesModel.build();
  static final UUID ORDERS = UUID.fromString("00000000-0000-4000-8000-00000000000a");
  static final UUID BILLS = UUID.fromString("00000000-0000-4000-8000-00000000000b");

  Path project(String prefix) throws Exception {
    repo = GitRepo.init(temp.resolve("repo"));
    var root = prefix.isEmpty() ? repo.dir() : repo.dir().resolve(prefix);
    for (var folder : List.of("models/orders", "models/bills"))
      try (var store = GenericStore.create(root.resolve(folder), base)) {
        // Written with the base content.
      }
    Files.writeString(root.resolve("architect-project.json"), "{}\n");
    Files.writeString(repo.dir().resolve("README.md"), "Repository\n");
    repo.commitAll("base");
    return root;
  }

  static List<Git.ModelFolder> folders() {
    return List.of(
        new Git.ModelFolder("models/orders", ORDERS, "Orders"),
        new Git.ModelFolder("models/bills", BILLS, "Bills"));
  }

  static void save(Path model, UnaryOperator<Snapshot> edit) throws Exception {
    try (var store = GenericStore.open(model, Capabilities.none())) {
      store.save(edit.apply(store.snapshot()));
    }
  }

  static UnaryOperator<Snapshot> rename(UUID id, String name) {
    return s -> s.edit().put(GenericMergeTest.with(s, id, "name", new Text(name))).build();
  }

  @Test
  void groupsChangesByModelProjectAndOutside() throws Exception {
    var root = project("");
    save(root.resolve("models/orders"), rename(BILLING, "Invoicing"));
    save(root.resolve("models/bills"), rename(LEDGER, "Books"));
    Files.writeString(root.resolve("architect-project.json"), "{ }\n");
    Files.createDirectories(root.resolve("profiles/x-1.0.0"));
    Files.writeString(root.resolve("profiles/x-1.0.0/profile.json"), "{}\n");

    var status = Git.open(root, repo.environment()).projectStatus(folders());
    assertEquals("", status.prefix());
    assertEquals(
        List.of("models/bills", "models/orders"),
        status.models().stream().map(ProjectStatus.ModelChanges::folder).toList());
    var bills = status.models().getFirst();
    assertEquals("Bills", bills.name());
    assertEquals(BILLS, bills.modelId());
    assertFalse(bills.separate());
    assertEquals(List.of("models/bills/" + ModelLayout.element(LEDGER)), paths(bills.files()));
    assertEquals(ModelLayout.element(LEDGER), bills.files().getFirst().modelPath());
    assertEquals(RecordRef.element(LEDGER), bills.files().getFirst().record());
    assertEquals(
        List.of("architect-project.json", "profiles/x-1.0.0/profile.json"),
        paths(status.projectFiles()));
    assertEquals(List.of(), status.outsideFiles());
    assertEquals(4, status.unstagedProjectPaths().size());
    assertTrue(status.stagedPaths().isEmpty());
  }

  @Test
  void aProjectInsideALargerRepositoryKeepsTheRestOutside() throws Exception {
    var root = project("design/shop");
    save(root.resolve("models/orders"), rename(BILLING, "Invoicing"));
    Files.writeString(repo.dir().resolve("README.md"), "Changed\n");
    var git = Git.open(root, repo.environment());
    var status = git.projectStatus(folders());
    assertEquals("design/shop/", status.prefix());
    assertEquals(1, status.models().size());
    assertEquals(
        "design/shop/models/orders/" + ModelLayout.element(BILLING),
        status.models().getFirst().files().getFirst().path());
    assertEquals(List.of("README.md"), paths(status.outsideFiles()));
    assertEquals(
        List.of("design/shop/models/orders/" + ModelLayout.element(BILLING)),
        status.unstagedProjectPaths(),
        "files outside the project are not the project's changes");

    git.stage(status.unstagedProjectPaths());
    status = git.projectStatus(folders());
    assertEquals(
        List.of("design/shop/models/orders/" + ModelLayout.element(BILLING)), status.stagedPaths());
  }

  @Test
  void aModelFolderWithItsOwnRepositoryIsReportedFromIt() throws Exception {
    var root = project("");
    var nested = GitRepo.init(root.resolve("models/bills"));
    nested.commitAll("own history");
    save(root.resolve("models/bills"), rename(LEDGER, "Books"));

    var status = Git.open(root, repo.environment()).projectStatus(folders());
    var bills = status.separateModels();
    assertEquals(1, bills.size());
    assertEquals(nested.dir().toRealPath(), bills.getFirst().ownRepository().toRealPath());
    assertEquals(List.of(ModelLayout.element(LEDGER)), paths(bills.getFirst().files()));
    assertTrue(
        status.unstagedProjectPaths().stream().noneMatch(p -> p.startsWith("models/bills")),
        status.unstagedProjectPaths().toString());
  }

  @Test
  void projectMergeDriverCoversEveryModelAndKeepsOtherInstallations() throws Exception {
    var root = project("design/shop");
    var model = Git.open(root.resolve("models/orders"), repo.environment());
    MergeDriverSetup.install(model, "architect");
    var other = Git.open(root.resolve("models/bills"), repo.environment());
    var change = MergeDriverSetup.install(other, "architect");
    assertTrue(
        change.attributes().contains("design/shop/models/orders/elements/** merge=architect"),
        "installing for a second model keeps the first: " + change.attributes());
    assertTrue(
        change.attributes().contains("design/shop/models/bills/elements/** merge=architect"));

    change = MergeDriverSetup.installProject(Git.open(root, repo.environment()), "architect");
    assertTrue(change.attributes().contains("design/shop/architect-project.json merge=architect"));
    assertTrue(change.attributes().contains("design/shop/models/*/elements/** merge=architect"));
    assertTrue(
        change.attributes().contains("design/shop/models/*/profiles/lock.json merge=architect"));
    var attr =
        repo.require(
            "check-attr",
            "merge",
            "--",
            "design/shop/models/new-one/" + ModelLayout.element(LEDGER));
    assertTrue(attr.trim().endsWith("merge: architect"), attr);
    attr = repo.require("check-attr", "merge", "--", "design/shop/profiles/x-1.0.0/profile.json");
    assertTrue(attr.trim().endsWith("merge: unspecified"), "the library is not merged: " + attr);

    assertTrue(MergeDriverSetup.remove(model));
    assertNull(MergeDriverSetup.installed(model));
  }

  @Test
  void indexStagesOfAConflictedFile() throws Exception {
    var root = project("");
    var file = root.resolve("architect-project.json");
    repo.require("branch", "feature");
    Files.writeString(file, "{\"ours\": 1}\n");
    repo.commitAll("ours");
    repo.require("checkout", "-q", "feature");
    Files.writeString(file, "{\"theirs\": 1}\n");
    repo.commitAll("theirs");
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    var git = Git.open(root, repo.environment());
    assertEquals("{}\n", new String(git.indexStage(1, "architect-project.json")));
    assertEquals("{\"ours\": 1}\n", new String(git.indexStage(2, "architect-project.json")));
    assertEquals("{\"theirs\": 1}\n", new String(git.indexStage(3, "architect-project.json")));
    var status = git.projectStatus(folders());
    assertEquals(1, status.conflictedProjectFiles().size());

    git.writeResolved("architect-project.json", "{\"both\": 1}\n".getBytes());
    assertEquals(List.of(), repo.unmergedPaths());
    assertEquals("{\"both\": 1}\n", Files.readString(file));
  }

  static List<String> paths(List<FileStatus> files) {
    return files.stream().map(FileStatus::path).toList();
  }
}
