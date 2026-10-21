import dev.architect.cli.Architect;
import dev.architect.commands.PrototypeSession;
import dev.architect.mcp.LocalAttachment;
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

/** Run with: java -cp architect.jar scripts/PackagedSmoke.java [--ui screenshot.png]. */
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

  static String info(McpSyncClient client) {
    var result = client.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of()));
    check(!Boolean.TRUE.equals(result.isError()), "Read-only query failed");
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
    while (!ready.call()) { if (System.nanoTime() > deadline) throw new AssertionError("UI timed out"); Thread.sleep(50); }
  }

  public static void main(String[] args) throws Exception {
    // Runs entirely against classes and service providers from the release JAR.
    var session = new PrototypeSession();
    try (var attachment = new LocalAttachment(session)) {
      var client = client(attachment.endpoint(), attachment.credential());
      try {
        check(client.initialize().protocolVersion().equals("2025-11-25"), "Protocol negotiation failed");
        check(info(client).contains("Réservable"), "Bundled Unicode fixture missing");
        session.rename(session.snapshot().elements().get(1).id(), "Shared sample");
        check(info(client).contains("Shared sample"), "HTTP does not see shared session");
      } finally { client.closeGracefully(); }
    }
    if (args.length > 0 && args[0].equals("--ui")) {
      try {
        Architect.main(new String[0]);
        await(() -> edt(() -> Frame.getFrames().length > 0 && Frame.getFrames()[0].isShowing()));
        var frame = edt(() -> (JFrame) Frame.getFrames()[0]);
        var robot = new Robot(); robot.setAutoDelay(80);
        edt(() -> { frame.toFront(); frame.requestFocus(); return null; });
        edt(() -> { find(frame,JTree.class,null).setSelectionRow(1); var field=find(frame,JTextField.class,null); field.requestFocusInWindow(); field.selectAll(); return null; });
        await(() -> edt(() -> find(frame,JTextField.class,null).isFocusOwner()));
        robot.waitForIdle();
        for (int key : new int[]{KeyEvent.VK_S,KeyEvent.VK_M,KeyEvent.VK_O,KeyEvent.VK_K,KeyEvent.VK_E,KeyEvent.VK_ENTER}) { robot.keyPress(key); robot.keyRelease(key); }
        robot.waitForIdle();
        await(() -> edt(() -> find(frame,JTree.class,null).getLastSelectedPathComponent().toString().equals("smoke")));
        edt(() -> { find(frame,JSlider.class,null).setValue(150); find(frame,JButton.class,"Enable read-only MCP attachment").doClick(); return null; });
        await(() -> edt(() -> find(frame,JTextArea.class,null).getText().startsWith("http://")));
        var details = edt(() -> find(frame,JTextArea.class,null).getText()).split("\nAuthorization: Bearer ",2);
        var client = client(details[0],details[1]);
        try { client.initialize(); check(info(client).contains("smoke"), "Attached client cannot see desktop rename"); }
        finally { client.closeGracefully(); }
        if(args.length > 1) {
          var path=Path.of(args[1]); Files.createDirectories(path.toAbsolutePath().getParent());
          // Revoke before capturing so credentials never enter screenshots/artifacts.
          edt(() -> { find(frame,JButton.class,"Disable MCP and revoke credential").doClick(); return null; });
          await(() -> edt(() -> find(frame,JTextArea.class,null).getText().equals("Attachment disabled")));
          ImageIO.write(robot.createScreenCapture(edt(frame::getBounds)),"png",path.toFile());
        }
      } finally { edt(() -> { for(var frame:Frame.getFrames()) frame.dispose(); return null; }); }
    }
    System.out.println("Packaged smoke passed" + (args.length > 0 ? " (including GUI)" : ""));
  }
}
