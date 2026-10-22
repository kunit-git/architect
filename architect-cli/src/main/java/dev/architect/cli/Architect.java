package dev.architect.cli;

import java.io.PrintStream;
import java.nio.file.*;
import java.util.Arrays;

public final class Architect {
  static final int USAGE = 2;
  static final String HELP =
      """
      Usage: java -jar architect.jar [command]

        (no command)                     open the desktop editor
        open <dir>                       open the desktop editor with a model directory
        init <dir> [--name <name>]       create a new native model in an absent or empty directory
        validate <dir>                   report storage and model diagnostics; exit 1 on errors
        check <dir>                      check layout, schema and canonical bytes; exit 1 on
                                         errors or non-canonical files
        canonicalize <dir>               rewrite non-canonical files through a journaled save
        recover <dir>                    complete or undo an interrupted save
        export <dir> --diagram <id|name> --output <file.svg>
                                         write a diagram as SVG (derived output, the same
                                         bytes as the desktop export); lists the diagrams when
                                         the diagram is not found
        mcp --model <dir> [--mode read-only|read-write]
                                         serve the model to one MCP agent over stdio (default
                                         read-only: verified disk snapshots, no lock taken;
                                         read-write: takes the model lock, edits need save_model)
        --help | --version

      Exit codes: 0 success, 1 diagnostics or operation failure, 2 usage error.
      Model commands never initialize the desktop UI and never create Git commits.""";

  private Architect() {}

  public static void main(String[] args) {
    int status = run(args, System.out, System.err);
    if (status != 0) System.exit(status);
  }

  public static int run(String[] args, PrintStream out, PrintStream err) {
    if (Arrays.equals(args, new String[] {"--version"})) {
      out.println(
          "Architect 0.1.0-SNAPSHOT (MVP, Phase 5; native format 1; MCP 2025-11-25; Java 25+)");
      return 0;
    }
    if (Arrays.equals(args, new String[] {"--help"})) {
      out.println(HELP);
      return 0;
    }
    if (args.length > 0 && args[0].equals("mcp")) return mcp(args, err);
    if (args.length > 0 && args[0].equals("export")) return export(args, out, err);
    if (args.length == 2 && args[0].equals("open")) return gui(Path.of(args[1]), err);
    if (args.length == 2
        || (args.length == 4 && args[0].equals("init") && args[2].equals("--name")))
      switch (args[0]) {
        case "init" -> {
          return ModelCommands.init(Path.of(args[1]), args.length == 4 ? args[3] : null, out, err);
        }
        case "validate" -> {
          return ModelCommands.validate(Path.of(args[1]), out);
        }
        case "check" -> {
          return ModelCommands.check(Path.of(args[1]), out);
        }
        case "canonicalize" -> {
          return ModelCommands.canonicalize(Path.of(args[1]), out, err);
        }
        case "recover" -> {
          return ModelCommands.recover(Path.of(args[1]), out, err);
        }
        default -> {}
      }
    if (args.length != 0) {
      err.println("Unsupported command or arguments. Use --help.");
      return USAGE;
    }
    return gui(null, err);
  }

  /** {@code mcp --model <dir> [--mode m]} in either order; stdout is reserved for the protocol. */
  private static int mcp(String[] args, PrintStream err) {
    Path model = null;
    var mode = dev.architect.mcp.AccessMode.READ_ONLY;
    var modeGiven = false;
    for (int i = 1; i < args.length; i += 2) {
      if (i + 1 >= args.length) return mcpUsage(err);
      switch (args[i]) {
        case "--model" -> {
          if (model != null) return mcpUsage(err);
          model = Path.of(args[i + 1]);
        }
        case "--mode" -> {
          if (modeGiven) return mcpUsage(err);
          modeGiven = true;
          try {
            mode = dev.architect.mcp.AccessMode.parse(args[i + 1]);
          } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            return USAGE;
          }
        }
        default -> {
          return mcpUsage(err);
        }
      }
    }
    if (model == null) return mcpUsage(err);
    try {
      dev.architect.mcp.StdioServer.run(model, mode, err);
      return 0;
    } catch (java.io.IOException e) {
      err.println("Cannot serve " + model + ": " + e.getMessage());
      return 1;
    }
  }

  /** {@code export <dir> --diagram <id|name> --output <file>}, options in either order. */
  private static int export(String[] args, PrintStream out, PrintStream err) {
    if (args.length != 6) return exportUsage(err);
    String diagram = null, output = null;
    for (int i = 2; i < args.length; i += 2) {
      switch (args[i]) {
        case "--diagram" -> {
          if (diagram != null) return exportUsage(err);
          diagram = args[i + 1];
        }
        case "--output" -> {
          if (output != null) return exportUsage(err);
          output = args[i + 1];
        }
        default -> {
          return exportUsage(err);
        }
      }
    }
    if (diagram == null || output == null) return exportUsage(err);
    return ModelCommands.export(Path.of(args[1]), diagram, Path.of(output), out, err);
  }

  private static int exportUsage(PrintStream err) {
    err.println(
        "Usage: java -jar architect.jar export <dir> --diagram <id|name> --output <file.svg>");
    return USAGE;
  }

  private static int mcpUsage(PrintStream err) {
    err.println("Usage: java -jar architect.jar mcp --model <dir> [--mode read-only|read-write]");
    return USAGE;
  }

  private static int gui(Path model, PrintStream err) {
    if (java.awt.GraphicsEnvironment.isHeadless()) {
      err.println(
          "The GUI requires a desktop-capable Java 25 runtime and a display. Use --help for headless commands.");
      return USAGE;
    }
    dev.architect.desktop.DesktopApplication.launch(model == null ? null : model.toAbsolutePath());
    return 0;
  }
}
