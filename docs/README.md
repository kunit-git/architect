# Documentation

## Using Architect

- [User guide](user-guide.md): installation, editing, diagrams, interchange and Git.
- [Agent setup](agent-guide.md) and [MCP reference](mcp.md): connections, tools and error semantics.
- [Release information](release.md): shipped capabilities, artifacts and limitations.
- [Samples](../samples/README.md): UML models and independent and derived profiles.

## Design and specifications

- [Architecture](architecture.md): module boundaries, runtime and editing contracts.
- [Native format 2](format-v2.md): current storage specification.
- [Native format 1](format-v1.md): superseded schemas; shared canonicalization and durability rules remain referenced by format 2.
- [Profile definitions](profile-definition.md): schema, compiler, rules, recipes, notation and libraries.
- [Projects](projects.md): models and the profile library they share, in one folder.
- [Profile editing](profile-editing.md): the next version of a library profile from typed edits.
- [UML design](uml-design.md): semantic representation decisions and diagnostic mappings.
- [SysML design](sysml-design.md): the bundled SysML v1 (derived from UML) and SysML v2 profiles: representation, diagrams and rules.
- [Standards](standards/README.md): pinned artifacts, coverage inventories and UML representation outcomes.
- [Requirements and test traceability](requirements.md): stable requirement IDs and evidence, including the mapping from retired tests.
- [Performance contract](performance.md), [profile budgets](profile-performance.md), and [dependency review](dependencies.md).

## Architectural decisions

ADRs retain their original context and approval status. Later decisions may supersede earlier
representations; the current format, profile reference and UML design describe the implemented runtime.

| Decision | Subject |
| --- | --- |
| [0001](adr/0001-foundations.md) | Java, Swing, packaging and testing foundations |
| [0002](adr/0002-native-format-v1.md) | Original native storage contract |
| [0003](adr/0003-domain-model-and-command-engine.md) | Domain model and transactions |
| [0004](adr/0004-mcp-server.md) | MCP and agent access |
| [0005](adr/0005-diagram-framework.md) | Diagram framework |
| [0006](adr/0006-component-modeling.md) | Component modeling |
| [0007](adr/0007-semantic-review-and-git.md) | Semantic review and Git |
| [0008](adr/0008-broader-uml-and-interchange.md) | UML families and interchange |
| [0009](adr/0009-relationships-owned-by-their-source.md) | Source-owned relationships |
| [0010](adr/0010-flows-between-activities.md) | Activity-ended flows |
| [0011](adr/0011-generic-semantic-representation.md) | Generic semantic representation |
| [0012](adr/0012-profile-definition-contract.md) | Profile definition contract |
| [0013](adr/0013-native-format-v2.md) | Profile-pinned storage |
| [0014](adr/0014-language-runtime-services.md) | Language services |
| [0015](adr/0015-one-profile-per-model.md) | One profile per model |
| [0016](adr/0016-sysml-semantic-backend.md) | SysML semantic backend |
| [0017](adr/0017-projects.md) | Projects |
| [0018](adr/0018-kerml-engine-and-text-notation.md) | KerML profile and engine, text notation, record migrations |

## Measurements and unfinished work

[Storage](storage-benchmark.md), [editing](edit-benchmark.md),
[desktop](desktop-benchmark.md) and [diagram](diagram-benchmark.md) benchmarks retain their
measurement conditions; historical measurements are not current performance guarantees.

The [roadmap](roadmap.md) contains only unfinished work and unresolved decisions. Completed
implementation plans and session status reports are available in Git history.
