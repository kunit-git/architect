# Release notes: MVP (Phase 5)

Architect 0.1.0 is the first usable release: class and component modeling in a desktop editor,
native Git-friendly storage, headless validation and export, and an MCP server for AI agents in
read-only and read/write modes. Status of the release gate: [phase-5.md](phase-5.md).

## Artifacts

| File | Purpose |
| --- | --- |
| `architect.jar` | The application for every supported platform: desktop editor, command-line tools and MCP server |
| `architect.jar.sha256` | SHA-256 checksum (`<hex>  architect.jar`), written by `scripts/verify-artifact.py` and published by CI next to the JAR |
| `samples/shop` | Sample component model ([user guide](user-guide.md#2-the-sample-project)) |
| [user-guide.md](user-guide.md), [agent-guide.md](agent-guide.md), [mcp.md](mcp.md) | User guide, agent setup guide, MCP contract |

Distribute only `architect.jar` (not `original-architect.jar`, the unshaded build
intermediate). The JAR is reproducible: two clean builds of the same commit produce identical
bytes (`scripts/reproducible-build.py`).

## Runtime requirements

- Java **25 or newer**; the desktop editor needs a desktop-capable runtime (`java.desktop`) and a
  display. Headless commands (`validate`, `check`, `export`, `diff`, `merge`, `mcp`, …) run with
  `-Djava.awt.headless=true` and never load the desktop toolkit.
- Optional: Git 2.30 or later for the review, conflict resolution and commit features (Phase 6);
  modeling, validation and directory `diff`/`merge` work without it.
- Supported platforms: Windows 11 x64, macOS 15 (arm64 and x64), Ubuntu 24.04 x64. The same JAR
  runs on all of them; no native libraries, installer, launcher script or network access.
- Verified offline: `scripts/verify-artifact.py` runs the JAR from a read-only directory whose
  path contains spaces and Unicode, with an empty home directory, no Maven cache, no
  `CLASSPATH` and all HTTP(S) traffic sent to an unreachable proxy, and creates, validates,
  checks and exports models.

## Supported UML subset

Architect does not claim full UML conformance. Supported constructs and their constraints:

| Construct | Supported | Constraints |
| --- | --- | --- |
| Model, Package | Yes | One root; acyclic single ownership; nested packages |
| Class, Interface, Primitive type | Yes | Name, visibility, abstract flag (classes), documentation; stable UUID |
| Attribute | Yes | Owned by class or interface; type, multiplicity, visibility, static, default value; ordered |
| Operation, Parameter | Yes | Return type, abstract, static; parameters with direction, type and multiplicity; ordered |
| Generalization | Yes | Between classifiers of the same kind; cycles reported |
| Interface realization | Yes | A class or component provides an interface |
| Usage (required interface) | Yes | A class or component requires an interface (owned by the client) |
| Dependency | Yes | Named, directed, between packages, classifiers, attributes, operations and ports |
| Association | Yes | Binary; end types, names, multiplicities, aggregation (shared/composite), navigability |
| Component | Yes | Owned by a package, the model or another component (a part); owns classes, interfaces, components and ports |
| Port | Yes | Owned by a component; typed by an interface, class or component; provided/required interfaces derived from the type |
| Assembly and delegation connectors | Yes | Owned by a component; join its ports, its parts and their ports; kind derived; interface fit checked (warning) |
| Class diagram, component diagram | Yes | Any number of views of an element; layout in separate presentation records |
| Other diagram families, profiles/stereotypes, XMI import/export | No | Planned from Phase 7 |

## Known limitations

- **Parts** are components owned by a component: a component type cannot be used as two parts,
  parts have no multiplicity, and there are no conjugated ports or n-ary/typed connectors.
- **Provided and required interfaces** are derived; they cannot be overridden per port.
- **Association-end notation**: the diamond is drawn at the end whose `aggregation` is set
  (ADR 0005); this reading awaits owner confirmation.
- **Labels** (relationship names, end labels, port names) are placed automatically and cannot
  be dragged; storing label positions needs a format change.
- **Diagram paste** copies shapes, not the relationships between the copies; use *Add to
  diagram* (Ctrl+Shift+A) on the copies to draw their relationships.
- **Git** (Phase 6): review, conflict resolution, staging and commits need Git 2.30 or later on
  the `PATH`. Merging, rebasing, checkout, pull and push are done in your Git client. Bend point
  lists merge as one value; octopus merges are left to Git. Git commands run on the desktop's
  event thread and may pause it briefly on very large repositories.
- **Text that does not fit** a shape is clipped; shapes never resize themselves.
- **Windows** has process-crash recovery for saves but no power-loss durability guarantee
  (directory flushes are not available to Java on Windows; see format-v1.md §7).
- **Accessibility**: keyboard access, accessible names and non-color cues are implemented; a
  screen-reader review (VoiceOver, NVDA, Orca) is still pending.
- **Format version 1** is still a draft until the Phase 1 gate is accepted; models created now
  will be migrated explicitly (never silently) if the format changes.
