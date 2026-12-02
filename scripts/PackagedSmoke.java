import dev.architect.cli.Architect;
import dev.architect.commands.generic.Editor;
import dev.architect.application.ApplicationRuntime;
import dev.architect.commands.generic.Session;
import dev.architect.commands.generic.SetValue;
import dev.architect.mcp.AccessMode;
import dev.architect.mcp.ActivityLog;
import dev.architect.mcp.LocalEndpoint;
import dev.architect.mcp.ProfileSource;
import dev.architect.mcp.ProfileTools;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.Capabilities;
import dev.architect.storage.GenericReader;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.net.URI;
import java.nio.file.*;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import javax.imageio.ImageIO;
import javax.swing.*;

/**
 * Run with: java -cp architect.jar scripts/PackagedSmoke.java [--ui screenshot.png]. Checks the
 * MCP HTTP endpoint on a live UML-profile session, then (with --ui) a keyboard-only editor workflow
 * on a display.
 */
class PackagedSmoke {
  static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }

  static McpSyncClient client(String endpoint, String token) {
    var uri = URI.create(endpoint);
    var transport = HttpClientStreamableHttpTransport.builder("http://" + uri.getAuthority())
        .endpoint(uri.getPath())
        .addHttpRequestCustomizer((request, method, url, body, context) ->
            request.header("Authorization", "Bearer " + token)).build();
    return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
  }

  static String call(McpSyncClient client, String tool, Map<String, Object> args) {
    var result = client.callTool(new McpSchema.CallToolRequest(tool, args));
    check(!Boolean.TRUE.equals(result.isError()), tool + " failed: " + result);
    return ((McpSchema.TextContent) result.content().getFirst()).text();
  }

  static <T> T edt(Callable<T> task) throws Exception {
    var future = new FutureTask<>(task); SwingUtilities.invokeAndWait(future); return future.get();
  }

  static <T extends Component> T find(Container parent, Class<T> type, String text) {
    for (var child : parent.getComponents()) {
      if (type.isInstance(child) && (text == null || child instanceof JButton button && button.getText().equals(text))) return type.cast(child);
      if (child instanceof Container nested) { var match = find(nested, type, text); if (match != null) return match; }
    }
    return null;
  }

  static void await(Callable<Boolean> ready) throws Exception {
    long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
    while (!ready.call()) { if (System.nanoTime() > deadline) { dumpFocus(); throw new AssertionError("UI timed out"); } Thread.sleep(50); }
  }

  /**
   * A dialog's text field has the keyboard focus. JOptionPane moves focus into its field only after
   * the dialog window gains focus, so waiting for the window alone lets typed keys get lost.
   */
  static void awaitDialogInput() throws Exception {
    await(() -> edt(() -> {
      var manager = KeyboardFocusManager.getCurrentKeyboardFocusManager();
      return manager.getFocusedWindow() instanceof JDialog
          && manager.getFocusOwner() instanceof javax.swing.text.JTextComponent;
    }));
  }

  /** What had the focus, and which windows were showing, when a wait timed out. */
  static void dumpFocus() {
    try {
      edt(() -> {
        var manager = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        System.err.println("Focused window: " + manager.getFocusedWindow());
        System.err.println("Focus owner: " + manager.getFocusOwner());
        for (var w : Window.getWindows())
          if (w.isShowing()) System.err.println("Showing: " + w.getClass().getName() + " " + (w instanceof Dialog d ? d.getTitle() : w instanceof Frame f ? f.getTitle() : ""));
        return null;
      });
    } catch (Exception e) { System.err.println("Focus dump failed: " + e); }
  }

  static Robot robot;

  static void key(int... keys) {
    for (int k : keys) robot.keyPress(k);
    for (int i = keys.length - 1; i >= 0; i--) robot.keyRelease(keys[i]);
    robot.waitForIdle();
  }

  /** Lowercase ASCII letters only: key codes are layout-independent for them. */
  static void type(String text) { for (char c : text.toCharArray()) key(KeyEvent.getExtendedKeyCodeForChar(c)); }

  /** Xvfb has no window manager to reactivate the frame after a dialog closes. */
  static void focusTree(JFrame frame) throws Exception {
    await(() -> edt(() -> {
      var manager = KeyboardFocusManager.getCurrentKeyboardFocusManager();
      if (!(manager.getFocusOwner() instanceof JTree)) { frame.toFront(); find(frame, JTree.class, null).requestFocus(); }
      return manager.getFocusOwner() instanceof JTree;
    }));
  }

  static final ApplicationRuntime RUNTIME =
      new ApplicationRuntime(
          UmlProfile.install(Capabilities.none()));

  /** A new UML-profile model, created by the release JAR's {@code init}. */
  static void init(Path dir, String name) {
    var status = Architect.run(new String[] {"init", dir.toString(), "--name", name}, System.out, System.err);
    check(status == 0, "init failed for " + dir);
  }

  static void cli(String... args) {
    var status = Architect.run(args, System.out, System.err);
    check(status == 0, String.join(" ", args) + " failed");
  }

  static Session open(Path dir) throws Exception {
    return Session.open(dir, RUNTIME.capabilities(), java.util.UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
  }

  public static void main(String[] args) throws Exception {
    // Runs entirely against classes and service providers from the release JAR.
    var mcpModel = Files.createTempDirectory("architect-mcp-smoke").resolve("modèle");
    init(mcpModel, "Réservable");
    try (var session = open(mcpModel);
        var endpoint =
            new LocalEndpoint(
                new ProfileTools(
                    ProfileSource.live(session, "desktop-session"),
                    AccessMode.READ_WRITE,
                    new ActivityLog(),
                    RUNTIME),
                0,
                java.time.Clock.systemUTC())) {
      var issued = endpoint.addClient("Smoke", AccessMode.READ_ONLY);
      var client = client(endpoint.url(), issued.credential());
      try {
        check(client.initialize().protocolVersion().equals("2025-11-25"), "Protocol negotiation failed");
        check(call(client, "get_model_info", Map.of()).contains("Réservable"), "Unicode model name missing");
        var root = session.state().snapshot().modelId();
        session.execute(SetValue.of(root, "name", new Value.Text("Shared session")));
        check(
            call(client, "get_items", Map.of("ids", java.util.List.of(root.toString())))
                .contains("Shared session"),
            "HTTP does not see the shared session");
        check(
            Boolean.TRUE.equals(
                client.callTool(new McpSchema.CallToolRequest("save_model", Map.of())).isError()),
            "A read-only client could call save_model");
        check(session.isDirty(), "The unsaved rename disappeared");
      } finally { client.closeGracefully(); }
    }
    if (args.length > 0 && args[0].equals("--ui")) {
      // Keyboard-only editor workflow on a real display: open, create, rename, save, exit.
      // The editor keeps models in projects and offers to import a model opened outside one.
      var temp = Files.createTempDirectory("architect-smoke");
      var project = temp.resolve("projet ✓");
      System.setProperty("architect.config.dir", temp.resolve("config").toString());
      cli("project", "init", project.toString(), "--name", "Smoke project");
      cli("project", "new", project.toString(), "--name", "Smoke");
      var model = project.resolve("models").resolve("smoke");
      try {
        Architect.main(new String[] {"open", model.toString()});
        await(() -> edt(() -> Frame.getFrames().length > 0 && Frame.getFrames()[0].isShowing()));
        var frame = edt(() -> (JFrame) Frame.getFrames()[0]);
        await(() -> edt(frame::getTitle).startsWith("Smoke"));
        robot = new Robot(); robot.setAutoDelay(40);
        focusTree(frame);
        key(KeyEvent.VK_SHIFT, KeyEvent.VK_F10);                 // context menu
        await(() -> edt(() -> MenuSelectionManager.defaultManager().getSelectedPath().length > 0));
        key(KeyEvent.VK_DOWN); key(KeyEvent.VK_ENTER);         // the first item, "New Element…"
        awaitDialogInput();
        type("enumeration"); key(KeyEvent.VK_ENTER);           // the picker: filter to a named element
        await(() -> edt(frame::getTitle).startsWith("*Smoke"));
        focusTree(frame);
        key(KeyEvent.VK_F2);                                      // rename the new item
        awaitDialogInput();
        key(KeyEvent.VK_CONTROL, KeyEvent.VK_A); type("smoke"); key(KeyEvent.VK_ENTER);
        await(() -> edt(() -> !(KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusedWindow() instanceof JDialog)));
        focusTree(frame);
        key(KeyEvent.VK_CONTROL, KeyEvent.VK_S);                  // save
        await(() -> !edt(frame::getTitle).startsWith("*"));
        if (args.length > 1) {
          var path = Path.of(args[1]); Files.createDirectories(path.toAbsolutePath().getParent());
          ImageIO.write(robot.createScreenCapture(edt(frame::getBounds)), "png", path.toFile());
        }
        key(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_W); // close the window
        await(() -> edt(() -> !frame.isDisplayable()));
        var saved = GenericReader.load(model, RUNTIME.capabilities()).snapshot();
        check(
            saved.items().stream().anyMatch(i -> i.get("name").equals(java.util.Optional.of(new Value.Text("smoke")))),
            "The renamed item was not saved");
      } finally { edt(() -> { for (var frame : Frame.getFrames()) frame.dispose(); return null; }); }
    }
    System.out.println("Packaged smoke passed" + (args.length > 0 ? " (including GUI)" : ""));
  }
}
