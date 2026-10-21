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
        mcp --prototype                  read-only stdio sample; no disk model or editing tools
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
      out.println("Architect 0.1.0-SNAPSHOT (Phase 3; native format 1; Java 25+)");
      return 0;
    }
    if (Arrays.equals(args, new String[] {"--help"})) {
      out.println(HELP);
      return 0;
    }
    if (Arrays.equals(args, new String[] {"mcp", "--prototype"})) {
      dev.architect.mcp.PrototypeMcp.stdio();
      return 0;
    }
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
