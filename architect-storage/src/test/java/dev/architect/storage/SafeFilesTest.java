package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Writes in a folder that may come from someone else (Git checks out symbolic links) never follow a
 * link planted in it: neither a link where the file or its temporary file goes, nor a linked folder
 * on the way.
 */
class SafeFilesTest {
  @TempDir Path temp;

  Path root() throws IOException {
    return Files.createDirectories(temp.resolve("root"));
  }

  Path victim() throws IOException {
    var victim = Files.createDirectories(temp.resolve("elsewhere")).resolve("victim.txt");
    Files.writeString(victim, "precious");
    return victim;
  }

  @Test
  void replacesAFileAndLeavesNoTemporaryFile() throws Exception {
    var root = root();
    var file = root.resolve("a").resolve("b.json");
    SafeFiles.replace(root, file, "one".getBytes());
    SafeFiles.replace(root, file, "two".getBytes());
    assertEquals("two", Files.readString(file));
    try (var names = Files.list(file.getParent())) {
      assertEquals(1, names.count());
    }
  }

  @Test
  void aPlantedTemporaryLinkIsNotFollowed() throws Exception {
    var root = root();
    var victim = victim();
    // The old writers used FILE + ".tmp"; a link there redirected their write.
    Files.createSymbolicLink(root.resolve("b.json.tmp"), victim);
    SafeFiles.replace(root, root.resolve("b.json"), "new".getBytes());
    assertEquals("precious", Files.readString(victim));
    assertEquals("new", Files.readString(root.resolve("b.json")));
  }

  @Test
  void aLinkInPlaceOfTheFileIsRefused() throws Exception {
    var root = root();
    var victim = victim();
    Files.createSymbolicLink(root.resolve("b.json"), victim);
    assertThrows(
        IOException.class, () -> SafeFiles.replace(root, root.resolve("b.json"), new byte[0]));
    assertEquals("precious", Files.readString(victim));
  }

  @Test
  void aLinkedFolderOnTheWayIsRefused() throws Exception {
    var root = root();
    var victim = victim();
    Files.createSymbolicLink(root.resolve(ModelLayout.LOCAL), victim.getParent());
    assertThrows(
        IOException.class,
        () -> SafeFiles.replace(root, root.resolve(ModelLayout.LOCAL).resolve("x"), new byte[0]));
    assertThrows(IOException.class, () -> SafeFiles.localFolder(root));
    assertThrows(
        IOException.class,
        () -> SafeFiles.check(root, root.resolve(ModelLayout.LOCAL).resolve("x")));
    try (var names = Files.list(victim.getParent())) {
      assertEquals(1, names.count());
    }
  }

  @Test
  void theLocalFolderIgnoresItselfAndKeepsAPlantedIgnoreLinkUnfollowed() throws Exception {
    var root = root();
    var folder = SafeFiles.localFolder(root);
    assertEquals("*\n", Files.readString(folder.resolve(".gitignore")));

    var other = Files.createDirectories(temp.resolve("other"));
    var target = temp.resolve("created-through-link");
    Files.createDirectories(other.resolve(ModelLayout.LOCAL));
    Files.createSymbolicLink(other.resolve(ModelLayout.LOCAL).resolve(".gitignore"), target);
    assertThrows(IOException.class, () -> SafeFiles.localFolder(other));
    assertFalse(Files.exists(target, LinkOption.NOFOLLOW_LINKS));
  }

  @Test
  void theRootItselfMayBeReachedThroughALink() throws Exception {
    var root = root();
    var alias = Files.createSymbolicLink(temp.resolve("alias"), root);
    SafeFiles.replace(alias, alias.resolve("b.json"), "x".getBytes());
    assertEquals("x", Files.readString(root.resolve("b.json")));
  }

  @Test
  void aPathOutsideTheRootIsRefused() throws Exception {
    var root = root();
    assertThrows(
        IOException.class,
        () -> SafeFiles.replace(root, root.resolve("../escaped.json"), new byte[0]));
    assertFalse(Files.exists(temp.resolve("escaped.json")));
  }
}
