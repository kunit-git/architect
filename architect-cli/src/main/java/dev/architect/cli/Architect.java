package dev.architect.cli;

import java.io.PrintStream;
import java.nio.file.*;
import java.util.*;

public final class Architect {
  static final int USAGE = 2;
  static final String HELP =
      """
      Usage: java -jar architect.jar [command]

        (no command)                     open the desktop editor
        open <dir>                       open the desktop editor with a project or model directory
        project init <dir> [--name <name>]
                                         create a project: a folder for models and the profile
                                         library they share (docs/projects.md)
        project import <project> <model-dir>
                                         copy a model into the project; the custom profile
                                         versions it uses join the library
        project new <project> --name <name> [--profile <dir|id>]
                                         create a model in the project (default: UML; an ID
                                         selects the newest library or bundled version)
        project add-profile <project> <profile-dir>
                                         add a profile version to the library
        project remove <project> <model> [--move-to <dir>] [--force]
                                         remove a model: delete its folder or move it out
        project edit-profile <project> <edits.json> --profile <id> [--to <version>] [--dry-run]
                                         apply edits (new properties, stereotypes, ...) to a
                                         library profile and add the next version
        project list|validate <project>  list the models and profiles / check them all
        project refresh-references <project>
                                         update the names of other models' elements that models
                                         reference, and drop references no longer used
        project upgrade <project> --profile <id> [--to <version> | <profile-id>[@<version>]]
                [--mapping <file.json>] [--dry-run] [--json]
                                         move every model of a profile to another (default: the
                                         newest) version from the library or bundled ones, or to
                                         a profile that extends it or that it extends; each
                                         model is saved on its own; blocked ones are not changed
        init <dir> [--name <name>] [--profile <dir|id> [--repository <dir>]...]
                                         create a new model in an absent or empty directory,
                                         selecting the bundled UML profile, or with --profile
                                         that profile folder or bundled profile ID; the profile
                                         is pinned inside the model
        validate <dir>                   report storage and model diagnostics; exit 1 on errors
        check <dir>                      check layout, schema and canonical bytes; exit 1 on
                                         errors or non-canonical files
        canonicalize <dir>               rewrite non-canonical files through a journaled save
        recover <dir>                    complete or undo an interrupted save
        export <dir> --diagram <id|name> --output <file.svg>
                                         write a diagram as SVG (derived output, the same
                                         bytes as the desktop export); lists the diagrams when
                                         the diagram is not found; a table or matrix as CSV, a
                                         text view as its text
        export <dir> --format <id> --output <file>
                                         write the model as a standard file (uml-xmi,
                                         sysml-text, kerml-text); derived output
        import <dir> <file> --format <id> [--into <package>] [--replace] [--dry-run] [--json]
                                         import a standard file as one transaction and save;
                                         additive unless --replace, which deletes what the
                                         target holds and the file does not
        text <dir> <id|A::B|/>           print an element's members in the model's textual
                                         notation (SysML, KerML)
        export-xmi <dir> --output <file.xmi>
                                         write the model as OMG XMI 2.5.1 (derived output,
                                         deterministic; diagrams are not written)
        import-xmi <dir> <file.xmi> [--into <package>] [--dry-run] [--json]
                                         import XMI into the model root or a package (ID or
                                         unique name) as one transaction, then save; re-imports
                                         update the same elements; prints what was not imported
                                         as is; --dry-run only reports and changes nothing
        diff <old-dir> <new-dir> [--json]
                                         semantic differences between two model directories,
                                         by element ID: additions, deletions, changed fields
                                         (moves, renames, reorders) and presentation changes
        review <dir> [<from-rev> [<to-rev>]] [--json]
                                         the same for a model in Git: from a revision (default
                                         HEAD) to another revision or to the files on disk
        merge <base-dir> <ours-dir> <theirs-dir> --output <dir>
                                         three-way semantic merge into a new directory; exit 1
                                         on conflicts (nothing written) or validation errors
        git-status <dir>                 branch, operation in progress and changed files, with
                                         the element each model file stores; for a project
                                         folder, grouped by model, project and outside files
        conflicts <dir>                  the conflicts of a stopped merge, rebase, cherry-pick or
                                         revert by element, with base, ours and theirs values;
                                         for a project folder, each conflicted model's
        resolve <dir> [--take ours|theirs|base] [--choices <file.json>] [--allow-invalid]
                                         write and stage the semantically resolved model; every
                                         conflict needs a choice; finish the operation in Git.
                                         For a project folder (no options): merge its project
                                         file by model and list the models still to resolve
        git-setup <dir> [--remove | --command <launcher>]
                                         install (or remove) the field-level merge driver for
                                         this repository only (.git/config, .git/info/attributes);
                                         for a project folder, for all its models and its file
        merge-driver %O %A %B %L %P      Git merge driver entry point (see git-setup)
        profile upgrade <model-dir> [--to <version> | <profile-id>[@<version>] | <profile-dir>]
                [--repository <dir>]... [--mapping <file.json>] [--dry-run] [--json]
                                         move a model to another (default: the newest) version
                                         of its profile, or to a profile that extends it or
                                         that it extends, bundled or in the profile folders:
                                         shows what changes and which items block, applies the
                                         mapping (renames, defaults, deletions) and saves, as
                                         one undoable transaction; nothing is written while any
                                         record would be invalid; --dry-run only reports
        profile rebase <dir> --base <profile-id>@<version> [--output <dir>] [--repository <dir>]...
                                         move a profile to another version of a profile it
                                         extends: lists every reference that breaks, with the
                                         base's changes, or writes the rebased copy
        profile validate <dir> [--repository <dir>]...
                                         check a profile package (files, dependencies, schema,
                                         stereotypes, diagrams, rules, notation, recipes); the
                                         repositories are folders of dependency packages, read
                                         offline; exit 1 on errors
        profile inspect <dir> [--repository <dir>]... [--json]
                                         print the compiled profile: stereotypes with inherited
                                         properties and roles, diagram types and palettes,
                                         constraints, and the lock with every package digest
        profile preview <dir> [--repository <dir>]... [--output <model-dir>] [--svg <dir>]
                                         build a sample model with every palette tool of a
                                         draft profile and report what each did; optionally
                                         write the sample model and its diagrams as SVG
        mcp --model <dir> | --project <dir> [--model <id|name>] [--mode read-only|read-write]
                                         serve the model to one MCP agent over stdio (default
                                         read-only: verified disk snapshots, no lock taken;
                                         read-write: takes the model lock, edits need save_model)
        --help | --version

      Models of native format 1 are not read: commands report UNSUPPORTED_FORMAT_VERSION and
      leave them unchanged.
      Exit codes: 0 success, 1 diagnostics or operation failure, 2 usage error.
      Model commands never initialize the desktop UI and never create Git commits or change
      Git history; 'resolve' stages files like 'git add'.""";

  private Architect() {}

  public static void main(String[] args) {
    int status = run(args, System.out, System.err);
    if (status != 0) System.exit(status);
  }

  public static int run(String[] args, PrintStream out, PrintStream err) {
    // Install the bundled profiles and capabilities before any client opens a model.
    var runtime = Installation.RUNTIME;
    if (Arrays.equals(args, new String[] {"--version"})) {
      out.println(
          "Architect 0.1.0-SNAPSHOT (profile milestone 4b; native format 2;"
              + " MCP 2025-11-25; Java 25+)");
      return 0;
    }
    if (Arrays.equals(args, new String[] {"--help"})) {
      out.println(HELP);
      return 0;
    }
    if (args.length > 0 && args[0].equals("mcp")) return mcp(args, err);
    if (args.length > 0 && args[0].equals("profile")) return profile(args, out, err);
    if (args.length > 0 && args[0].equals("project")) return ProjectCommands.run(args, out, err);
    if (args.length > 0 && args[0].equals("export")) return export(args, out, err);
    if (args.length > 0 && args[0].equals("export-xmi")) return exportXmi(args, out, err);
    if (args.length > 0 && args[0].equals("import")) return importFile(args, out, err);
    if (args.length > 0 && args[0].equals("import-xmi")) return importXmi(args, out, err);
    if (args.length > 0 && args[0].equals("merge-driver"))
      return GitCommands.mergeDriver(args, err);
    if (args.length > 0)
      switch (args[0]) {
        case "diff", "review", "merge", "git-status", "conflicts", "resolve", "git-setup" -> {
          return git(args, out, err);
        }
        default -> {}
      }
    if (args.length == 2 && args[0].equals("open")) return gui(Path.of(args[1]), err);
    if (args.length == 3 && args[0].equals("text"))
      return ModelCommands.text(Path.of(args[1]), args[2], out, err);
    if (args.length > 0 && args[0].equals("init")) return init(args, out, err);
    if (args.length == 2)
      switch (args[0]) {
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

  /** {@code init <dir> [--name <name>] [--profile <dir> [--repository <dir>]...]}, any order. */
  private static int init(String[] args, PrintStream out, PrintStream err) {
    String dir = null, name = null, profile = null;
    var repositories = new ArrayList<Path>();
    for (int i = 1; i < args.length; i++) {
      switch (args[i]) {
        case "--name" -> {
          if (name != null || i + 1 >= args.length) return gitUsage(args[0], err);
          name = args[++i];
        }
        case "--profile" -> {
          if (profile != null || i + 1 >= args.length) return gitUsage(args[0], err);
          profile = args[++i];
        }
        case "--repository" -> {
          if (i + 1 >= args.length) return gitUsage(args[0], err);
          repositories.add(Path.of(args[++i]));
        }
        default -> {
          if (args[i].startsWith("--") || dir != null) return gitUsage(args[0], err);
          dir = args[i];
        }
      }
    }
    if (dir == null || (profile == null && !repositories.isEmpty())) return gitUsage(args[0], err);
    return profile == null
        ? ModelCommands.init(Path.of(dir), name, out, err)
        : ModelCommands.initProfile(Path.of(dir), name, Path.of(profile), repositories, out, err);
  }

  /**
   * {@code mcp --model <dir> | --project <dir> [--model <key>]} and {@code [--mode m]}, in any
   * order; stdout is reserved for the protocol.
   */
  private static int mcp(String[] args, PrintStream err) {
    Path model = null;
    Path project = null;
    String modelKey = null;
    var mode = dev.architect.mcp.AccessMode.READ_ONLY;
    var modeGiven = false;
    for (int i = 1; i < args.length; i += 2) {
      if (i + 1 >= args.length) return mcpUsage(err);
      switch (args[i]) {
        case "--model" -> {
          if (modelKey != null) return mcpUsage(err);
          modelKey = args[i + 1];
        }
        case "--project" -> {
          if (project != null) return mcpUsage(err);
          project = Path.of(args[i + 1]);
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
    if (modelKey == null && project == null) return mcpUsage(err);
    java.util.UUID initial = null;
    if (project == null) {
      model = Path.of(modelKey);
      // A model inside a project serves the project, with that model open (docs/mcp.md).
      var root = dev.architect.project.Project.rootOf(model.toAbsolutePath().normalize());
      if (root.isPresent()) {
        try {
          var p = dev.architect.project.Project.open(root.get());
          var entry = p.modelAt(model);
          if (entry.isPresent()) {
            project = root.get();
            initial = entry.get().id();
          }
        } catch (java.io.IOException | dev.architect.project.ProjectException e) {
          // Served as a single model.
        }
      }
    } else if (modelKey != null) {
      // A model of the project by ID, folder (models/x or x) or name.
      try {
        var p = dev.architect.project.Project.open(project);
        var entry = p.find(modelKey, Installation.RUNTIME.capabilities());
        if (entry.isEmpty()) {
          err.println(
              "No single model '"
                  + modelKey
                  + "' in project '"
                  + p.name()
                  + "'; see 'project list'");
          return 1;
        }
        initial = entry.get().id();
      } catch (java.io.IOException | dev.architect.project.ProjectException e) {
        err.println("Cannot open project " + project + ": " + e.getMessage());
        return 1;
      }
    }
    try {
      if (project != null)
        dev.architect.mcp.StdioServer.runProject(project, initial, mode, err, Installation.RUNTIME);
      else dev.architect.mcp.StdioServer.run(model, mode, err, Installation.RUNTIME);
      return 0;
    } catch (java.io.IOException e) {
      err.println("Cannot serve " + (project != null ? project : model) + ": " + e.getMessage());
      return 1;
    }
  }

  /**
   * {@code export <dir> --diagram <id|name> --output <file>} or {@code export <dir> --format <id>
   * --output <file>}, options in either order.
   */
  private static int export(String[] args, PrintStream out, PrintStream err) {
    if (args.length != 6) return exportUsage(err);
    String diagram = null, format = null, output = null;
    for (int i = 2; i < args.length; i += 2) {
      switch (args[i]) {
        case "--diagram" -> {
          if (diagram != null) return exportUsage(err);
          diagram = args[i + 1];
        }
        case "--format" -> {
          if (format != null) return exportUsage(err);
          format = args[i + 1];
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
    if (output == null || (diagram == null) == (format == null)) return exportUsage(err);
    if (format != null)
      return InterchangeCommands.export(Path.of(args[1]), format, Path.of(output), out, err);
    return ModelCommands.export(Path.of(args[1]), diagram, Path.of(output), out, err);
  }

  /**
   * {@code import <dir> <file> --format <id> [--into <package>] [--replace] [--dry-run] [--json]},
   * options in any order.
   */
  private static int importFile(String[] args, PrintStream out, PrintStream err) {
    if (args.length < 5) return importUsage(err);
    String format = null, into = null;
    boolean replace = false, dryRun = false, json = false;
    for (int i = 3; i < args.length; i++) {
      switch (args[i]) {
        case "--format" -> {
          if (format != null || i + 1 >= args.length) return importUsage(err);
          format = args[++i];
        }
        case "--into" -> {
          if (into != null || i + 1 >= args.length) return importUsage(err);
          into = args[++i];
        }
        case "--replace" -> replace = true;
        case "--dry-run" -> dryRun = true;
        case "--json" -> json = true;
        default -> {
          return importUsage(err);
        }
      }
    }
    if (format == null) return importUsage(err);
    return InterchangeCommands.importFile(
        Path.of(args[1]), Path.of(args[2]), format, into, replace, dryRun, json, out, err);
  }

  private static int importUsage(PrintStream err) {
    err.println(
        "Usage: architect import <dir> <file> --format <id> [--into <package>] [--replace]"
            + " [--dry-run] [--json]");
    return USAGE;
  }

  /** {@code export-xmi <dir> --output <file>}. */
  private static int exportXmi(String[] args, PrintStream out, PrintStream err) {
    if (args.length != 4 || !args[2].equals("--output")) return gitUsage(args[0], err);
    return InterchangeCommands.exportXmi(Path.of(args[1]), Path.of(args[3]), out, err);
  }

  /**
   * {@code import-xmi <dir> <file> [--into <package>] [--dry-run] [--json]}, options in any order.
   */
  private static int importXmi(String[] args, PrintStream out, PrintStream err) {
    var positional = new ArrayList<String>();
    String into = null;
    boolean dryRun = false, json = false;
    for (int i = 1; i < args.length; i++) {
      switch (args[i]) {
        case "--into" -> {
          if (into != null || i + 1 >= args.length) return gitUsage(args[0], err);
          into = args[++i];
        }
        case "--dry-run" -> {
          if (dryRun) return gitUsage(args[0], err);
          dryRun = true;
        }
        case "--json" -> {
          if (json) return gitUsage(args[0], err);
          json = true;
        }
        default -> {
          if (args[i].startsWith("--")) return gitUsage(args[0], err);
          positional.add(args[i]);
        }
      }
    }
    if (positional.size() != 2) return gitUsage(args[0], err);
    return InterchangeCommands.importXmi(
        Path.of(positional.get(0)), Path.of(positional.get(1)), into, dryRun, json, out, err);
  }

  /**
   * {@code profile validate|inspect <dir> [--repository <dir>]... [--json]}, options in any order;
   * {@code --json} is for {@code inspect} only.
   */
  private static int profile(String[] args, PrintStream out, PrintStream err) {
    if (args.length >= 2 && args[1].equals("upgrade")) return upgrade(args, out, err);
    if (args.length >= 2 && args[1].equals("rebase")) return rebase(args, out, err);
    if (args.length < 2
        || !(args[1].equals("validate") || args[1].equals("inspect") || args[1].equals("preview")))
      return profileUsage(err);
    var positional = new ArrayList<String>();
    var repositories = new ArrayList<Path>();
    boolean json = false;
    Path output = null, svg = null;
    for (int i = 2; i < args.length; i++) {
      switch (args[i]) {
        case "--repository" -> {
          if (i + 1 >= args.length) return profileUsage(err);
          repositories.add(Path.of(args[++i]));
        }
        case "--json" -> {
          if (json || !args[1].equals("inspect")) return profileUsage(err);
          json = true;
        }
        case "--output", "--svg" -> {
          if (!args[1].equals("preview") || i + 1 >= args.length) return profileUsage(err);
          var given = Path.of(args[i + 1]);
          if (args[i].equals("--output")) {
            if (output != null) return profileUsage(err);
            output = given;
          } else {
            if (svg != null) return profileUsage(err);
            svg = given;
          }
          i++;
        }
        default -> {
          if (args[i].startsWith("--")) return profileUsage(err);
          positional.add(args[i]);
        }
      }
    }
    if (positional.size() != 1) return profileUsage(err);
    var dir = Path.of(positional.getFirst());
    return switch (args[1]) {
      case "validate" -> ProfileCommands.validate(dir, repositories, out);
      case "inspect" -> ProfileCommands.inspect(dir, repositories, json, out, err);
      default -> ProfileCommands.preview(dir, repositories, output, svg, out, err);
    };
  }

  /**
   * {@code profile upgrade <model> [--to <version>|<profile-id>[@<version>]|<profile-dir>]
   * [--repository <dir>]... [--mapping <file.json>] [--dry-run] [--json]}, options in any order. A
   * profile ID or folder changes the model to an extension of its profile, or to the profile it
   * extends.
   */
  private static int upgrade(String[] args, PrintStream out, PrintStream err) {
    var positional = new ArrayList<String>();
    var repositories = new ArrayList<Path>();
    String to = null;
    Path mapping = null;
    boolean dryRun = false, json = false;
    for (int i = 2; i < args.length; i++) {
      switch (args[i]) {
        case "--repository" -> {
          if (i + 1 >= args.length) return upgradeUsage(err);
          repositories.add(Path.of(args[++i]));
        }
        case "--to" -> {
          if (to != null || i + 1 >= args.length) return upgradeUsage(err);
          to = args[++i];
        }
        case "--mapping" -> {
          if (mapping != null || i + 1 >= args.length) return upgradeUsage(err);
          mapping = Path.of(args[++i]);
        }
        case "--dry-run" -> {
          if (dryRun) return upgradeUsage(err);
          dryRun = true;
        }
        case "--json" -> {
          if (json) return upgradeUsage(err);
          json = true;
        }
        default -> {
          if (args[i].startsWith("--")) return upgradeUsage(err);
          positional.add(args[i]);
        }
      }
    }
    if (positional.size() != 1) return upgradeUsage(err);
    // --to is a version of the model's profile, another profile's ID (optionally @version), or a
    // profile folder.
    String profile = null, version = to;
    if (to != null && !isVersion(to)) {
      int at = to.lastIndexOf('@');
      profile = at > 0 ? to.substring(0, at) : to;
      version = at > 0 ? to.substring(at + 1) : null;
    }
    return ProfileCommands.upgrade(
        Path.of(positional.getFirst()),
        repositories,
        profile,
        version,
        mapping,
        dryRun,
        json,
        out,
        err);
  }

  private static boolean isVersion(String text) {
    try {
      dev.architect.model.generic.Version.parse(text);
      return true;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static int upgradeUsage(PrintStream err) {
    err.println(
        "Usage: java -jar architect.jar profile upgrade <model-dir> [--to <version> |"
            + " <profile-id>[@<version>] | <profile-dir>] [--repository <dir>]... [--mapping"
            + " <file.json>] [--dry-run] [--json]");
    return USAGE;
  }

  /**
   * {@code profile rebase <dir> --base <id>@<version> [--output <dir>] [--repository <dir>]...},
   * options in any order.
   */
  private static int rebase(String[] args, PrintStream out, PrintStream err) {
    var positional = new ArrayList<String>();
    var repositories = new ArrayList<Path>();
    String base = null;
    Path output = null;
    for (int i = 2; i < args.length; i++) {
      switch (args[i]) {
        case "--repository" -> {
          if (i + 1 >= args.length) return rebaseUsage(err);
          repositories.add(Path.of(args[++i]));
        }
        case "--base" -> {
          if (base != null || i + 1 >= args.length) return rebaseUsage(err);
          base = args[++i];
        }
        case "--output" -> {
          if (output != null || i + 1 >= args.length) return rebaseUsage(err);
          output = Path.of(args[++i]);
        }
        default -> {
          if (args[i].startsWith("--")) return rebaseUsage(err);
          positional.add(args[i]);
        }
      }
    }
    if (positional.size() != 1 || base == null) return rebaseUsage(err);
    return ProfileCommands.rebase(
        Path.of(positional.getFirst()), repositories, base, output, out, err);
  }

  private static int rebaseUsage(PrintStream err) {
    err.println(
        "Usage: java -jar architect.jar profile rebase <profile-dir> --base <profile-id>@<version>"
            + " [--output <dir>] [--repository <dir>]...");
    return USAGE;
  }

  private static int profileUsage(PrintStream err) {
    err.println(
        "Usage: java -jar architect.jar profile validate|inspect|preview <dir> [--repository"
            + " <dir>]... [--json] [--output <model-dir>] [--svg <dir>]");
    return USAGE;
  }

  /** The review, merge and repository commands; see {@link #HELP} for their syntax. */
  private static int git(String[] args, PrintStream out, PrintStream err) {
    var positional = new ArrayList<String>();
    var options = new HashMap<String, String>();
    var flags = new HashSet<String>();
    for (int i = 1; i < args.length; i++) {
      var a = args[i];
      switch (a) {
        case "--json", "--allow-invalid", "--remove" -> {
          if (!flags.add(a)) return gitUsage(args[0], err);
        }
        case "--output", "--take", "--choices", "--command" -> {
          if (i + 1 >= args.length || options.put(a, args[++i]) != null)
            return gitUsage(args[0], err);
        }
        default -> {
          if (a.startsWith("--")) return gitUsage(args[0], err);
          positional.add(a);
        }
      }
    }
    var allowed =
        switch (args[0]) {
          case "diff", "review" -> Set.of("--json");
          case "merge" -> Set.of("--output");
          case "resolve" -> Set.of("--take", "--choices", "--allow-invalid");
          case "git-setup" -> Set.of("--remove", "--command");
          default -> Set.<String>of();
        };
    for (var given : flags) if (!allowed.contains(given)) return gitUsage(args[0], err);
    for (var given : options.keySet()) if (!allowed.contains(given)) return gitUsage(args[0], err);
    boolean json = flags.contains("--json");
    int n = positional.size();
    return switch (args[0]) {
      case "diff" ->
          n == 2
              ? GitCommands.diff(
                  Path.of(positional.get(0)), Path.of(positional.get(1)), json, out, err)
              : gitUsage(args[0], err);
      case "review" ->
          n >= 1 && n <= 3
              ? GitCommands.review(
                  Path.of(positional.get(0)),
                  n > 1 ? positional.get(1) : null,
                  n > 2 ? positional.get(2) : null,
                  json,
                  out,
                  err)
              : gitUsage(args[0], err);
      case "merge" ->
          n == 3 && options.containsKey("--output")
              ? GitCommands.merge(
                  Path.of(positional.get(0)),
                  Path.of(positional.get(1)),
                  Path.of(positional.get(2)),
                  Path.of(options.get("--output")),
                  out,
                  err)
              : gitUsage(args[0], err);
      case "git-status" ->
          n == 1
              ? GitCommands.status(Path.of(positional.get(0)), out, err)
              : gitUsage(args[0], err);
      case "conflicts" ->
          n == 1
              ? GitCommands.conflicts(Path.of(positional.get(0)), out, err)
              : gitUsage(args[0], err);
      case "resolve" ->
          n == 1
              ? GitCommands.resolve(
                  Path.of(positional.get(0)),
                  options.get("--take"),
                  options.containsKey("--choices") ? Path.of(options.get("--choices")) : null,
                  flags.contains("--allow-invalid"),
                  out,
                  err)
              : gitUsage(args[0], err);
      case "git-setup" ->
          n == 1 && !(flags.contains("--remove") && options.containsKey("--command"))
              ? GitCommands.setup(
                  Path.of(positional.get(0)),
                  flags.contains("--remove"),
                  options.get("--command"),
                  out,
                  err)
              : gitUsage(args[0], err);
      default -> gitUsage(args[0], err);
    };
  }

  private static int gitUsage(String command, PrintStream err) {
    var usage =
        HELP.lines()
            .map(String::strip)
            .filter(l -> l.startsWith(command + " "))
            .findFirst()
            .orElse(command);
    err.println("Usage: java -jar architect.jar " + usage.replaceAll("\\s{2,}.*$", ""));
    return USAGE;
  }

  private static int exportUsage(PrintStream err) {
    err.println(
        "Usage: java -jar architect.jar export <dir> (--diagram <id|name> | --format <id>)"
            + " --output <file>");
    return USAGE;
  }

  private static int mcpUsage(PrintStream err) {
    err.println(
        "Usage: java -jar architect.jar mcp --model <dir> | --project <dir> [--model <id|name>]"
            + " [--mode read-only|read-write]");
    return USAGE;
  }

  private static int gui(Path model, PrintStream err) {
    if (java.awt.GraphicsEnvironment.isHeadless()) {
      err.println(
          "The GUI requires a desktop-capable Java 25 runtime and a display. Use --help for headless commands.");
      return USAGE;
    }
    dev.architect.desktop.DesktopApplication.launch(
        model == null ? null : model.toAbsolutePath(), Installation.RUNTIME);
    return 0;
  }
}
