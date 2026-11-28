package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.uml.UmlSamples;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Help ▸ About in tabs: the product, the window's project or model with statistics, the system, and
 * the shipped open-source packages with each one's license text.
 */
class AboutPanelTest {
  /** The notices as committed for the release JAR (architect-cli), read through a class loader. */
  static ThirdPartyNotices committedNotices() throws Exception {
    var resources = Path.of("..", "architect-cli", "src", "main", "resources").toUri().toURL();
    return ThirdPartyNotices.of(new URLClassLoader(new java.net.URL[] {resources}, null));
  }

  static AboutPanel panel(AboutInfo.Window window, ThirdPartyNotices notices) {
    return new AboutPanel(window, List.of(), e -> Optional.empty(), notices, Runnable::run);
  }

  @Test
  void theOpenSourceTabShowsTheLicenseOfTheSelectedPackage() throws Exception {
    var notices = committedNotices();
    assertEquals(24, notices.packages().size(), "every package of INDEX.txt");
    Edt.run(
        () -> {
          var about = panel(new AboutInfo.Window(null, List.of(), null), notices);
          assertEquals(AboutPanel.TABS, titles(about));
          var box = about.packages();
          assertEquals(24, box.getItemCount());
          var names = new java.util.ArrayList<String>();
          for (int i = 0; i < box.getItemCount(); i++) names.add(box.getItemAt(i).artifact());
          assertEquals(
              names.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(), names, "by name");

          select(box, "jackson-core");
          assertTrue(
              about
                  .licenseText()
                  .startsWith("tools.jackson.core:jackson-core:3.2.4\nLicense: Apache-2.0\n"),
              "the notice names the package, its license and its source");
          assertTrue(about.licenseText().contains("FastDoubleParser"), "bundled code's notice");

          select(box, "mcp");
          assertTrue(about.licenseText().contains("MIT License"), about.licenseText());
          assertTrue(box.getItemAt(box.getSelectedIndex()).label().endsWith(" — MIT"));
        });
  }

  @Test
  void withoutBundledNoticesTheTabSaysWhereTheyAre() throws Exception {
    var none = ThirdPartyNotices.of(new URLClassLoader(new java.net.URL[0], null));
    assertTrue(none.packages().isEmpty());
    Edt.run(
        () -> {
          var about = panel(new AboutInfo.Window(null, List.of(), null), none);
          assertEquals(0, about.packages().getItemCount());
          assertTrue(about.projectRowsText().isEmpty(), "nothing open");
        });
  }

  @Test
  void anIndexLineNeverNamesAFileOutsideTheNoticeFolder() throws Exception {
    var packages =
        ThirdPartyNotices.parse(
            "header\n\na:b:1 — MIT — b-1.txt\nnot a package line\nc:d:2 — MIT — ../secret.txt\n");
    assertEquals(2, packages.size());
    var notices = committedNotices();
    var escaping =
        packages.stream().filter(p -> p.artifact().equals("d")).findFirst().orElseThrow();
    assertTrue(notices.text(escaping).contains("is missing"), notices.text(escaping));
  }

  @Test
  void aStandaloneModelIsCountedOnTheProjectTab() throws Exception {
    var shop = UmlSamples.shop();
    Edt.run(
        () -> {
          var about =
              panel(
                  new AboutInfo.Window(null, List.of(shop), shop, java.util.Set.of(shop.modelId())),
                  committedNotices());
          var rows = about.projectRowsText();
          assertEquals(1, rows.size(), "one model, no total row");
          assertTrue(rows.getFirst().contains(" | open, active, unsaved | "), rows.getFirst());
          var elements =
              shop.items().stream()
                  .filter(i -> !shop.environment().isConnection(i.stereotype()))
                  .count();
          assertTrue(rows.getFirst().contains(" | " + elements + " | "), rows.getFirst());
          assertTrue(about.details().startsWith("Architect "), "the text report for Copy");
        });
  }

  static List<String> titles(AboutPanel about) {
    var titles = new java.util.ArrayList<String>();
    for (int i = 0; i < about.tabs().getTabCount(); i++) titles.add(about.tabs().getTitleAt(i));
    return titles;
  }

  static void select(javax.swing.JComboBox<ThirdPartyNotices.Package> box, String artifact) {
    for (int i = 0; i < box.getItemCount(); i++)
      if (box.getItemAt(i).artifact().equals(artifact)) {
        box.setSelectedIndex(i);
        return;
      }
    throw new AssertionError("no package " + artifact);
  }
}
