# Profile definition reference (schema versions 1 and 2)

An **Architect profile** is a versioned package of JSON files that
defines a modeling language: its stereotypes (the types of model items, connections included),
diagram types with palettes and creation recipes, constraints in a bounded rule language, and
notation. Profiles are data: nothing in a package is executed, loaded as code or fetched
([ADR 0012](adr/0012-profile-definition-contract.md), [ADR 0014](adr/0014-language-runtime-services.md)).
The worked example is [samples/profiles/services](../samples/profiles/services); the schema 2
features without Java are in [samples/profiles/tasks](../samples/profiles/tasks).

The JSON Schemas are `profile-definition-1.schema.json` and `profile-definition-2.schema.json` in
`architect-profiles/src/main/resources/dev/architect/profiles/`; point an editor at
`#/$defs/manifest` for `profile.json` and at `#/$defs/stereotype`, `#/$defs/diagram` (schema 2 also
`#/$defs/diagramExtension`), `#/$defs/notation` or `#/$defs/constraint` for the files the manifest
lists. The compiler accepts exactly the keys the schema of the package's `schemaVersion` lists (a
test keeps them equal) and checks everything a schema cannot.

**Schema versions** ([ADR 0019](adr/0019-definition-schema-2.md)). `schemaVersion` 2 is schema 1
plus diagram extension and inheritance (§8, *Extending and inheriting diagram types*), property
roles and expression derivations (§6), the operators `concat`, `join`, `reverse`, `first`, `if`,
`add`, `sub` and `mul`, and model-scoped uniqueness (§9). Architect
reads both; a higher version is `UNSUPPORTED_SCHEMA_VERSION`, and a schema 2 key in a schema 1
package is `UNKNOWN_KEY`. A closure may mix versions, so a schema 2 extension of bundled UML (schema
1) is fine. Bundled packages stay at schema 1 until a new version of them is cut.

## 1. Workflow

```sh
java -jar architect.jar profile validate <dir> [--repository <dir>]...
java -jar architect.jar profile inspect <dir> [--repository <dir>]... [--json]
java -jar architect.jar profile preview <dir> [--repository <dir>]... [--output <model-dir>] [--svg <dir>]
java -jar architect.jar init <model-dir> --profile <dir> [--repository <dir>]... [--name <name>]
```

`validate` reads the package, resolves its dependencies from the repository folders (a folder
containing `profile.json` is one package; otherwise each subfolder with one is), compiles it and
prints every problem as `severity CODE <package>@<version>/<file>#<JSON pointer>: message`. It exits
1 on errors; warnings pass. `inspect` prints the compiled catalog: every stereotype with its
inherited properties, containment roles, connection roles and presentations; diagram types and
palettes; constraints; and the lock with each package's digest. `--json` prints the same as
canonical JSON. Both are headless and never initialize AWT or Swing.

`preview` builds a sample model with a diagram of each entry type and runs every palette tool
(shape tools twice, so connection tools find two endpoints) with inputs bound to items the sample
already has, through the same recipe edit as the desktop and MCP. It prints what each tool did
(`ran`, `rejected` with the profile's findings, `skipped` when no item fits an input), the scenes'
drawing problems and the sample's findings, and can write the sample model and one SVG per
diagram; it exits 1 unless every tool ran. `init --profile` creates a model selecting the profile;
the model pins a copy of every package, so it opens without the profile folder. The desktop offers
the same as *Validate profile folder…*, *Preview profile folder…* (a temporary model deleted on
close) and *New Model…* (choosing *Profile folder…*); MCP describes the selected profile with the same catalog. All of
them use the same loader (`Profiles`), environment and catalog.

## 2. Package layout

```text
profile.json                 the manifest
stereotypes/<name>.json      one stereotype per file, connections included
diagrams/<name>.json         one diagram type per file, with its palette and recipes
rules/<name>.json            one constraint per file
notation/<name>.json         one presentation per file
assets/<name>.svg|.png       static symbols
libraries/<name>.json        library content: model items with stable IDs (§11)
examples/…                   sample models (listed, not interpreted yet)
```

The manifest enumerates every file by role; a file name never gives identity, every descriptor
states its ID. Files the manifest does not list are ignored with an `UNLISTED_FILE` warning; hidden
files (a name starting with `.`) are ignored silently. Paths are relative, at most eight segments
of `[A-Za-z0-9_-][A-Za-z0-9._-]*`, never `.` or `..`, and unique ignoring case. Limits: 4,096
files, 1 MiB per file, 32 MiB per package. Symbolic links are refused. Definition files are
canonical JSON (two-space indentation, LF, one final newline); other formatting is accepted with a
`NON_CANONICAL` warning.

**Digest.** A package's digest is `sha256:` and the SHA-256 of the canonical JSON index
`{"files": [{"path", "sha256"}, …]}` of its manifest and listed files, sorted by path. It does not
depend on where or how the files were read.

## 3. Identity and versions

| Identifier | Form | Example |
| --- | --- | --- |
| Profile ID | lowercase reverse-DNS namespace | `com.example.services` |
| Stereotype, diagram type | `<namespace>:<Name>`; a bare `Name` is qualified with the file's package | `com.example.services:Service` |
| Presentation | `<namespace>:<Local.name>` | `com.example.services:Service.box` |
| Property, field, role, input, step, variable | `lowerCamel` | `onCall` |
| Constraint code | `UPPER_SNAKE` | `SERVICE_WITHOUT_ON_CALL` |

A package declares IDs only in its own namespace (`FOREIGN_NAMESPACE`). `org.architect` and its
subnamespaces are reserved for bundled profiles (`RESERVED_NAMESPACE`). Five versions stay
independent: the native model format, this definition schema (`schemaVersion`, 1 or 2), the package
version (`packageVersion`, `MAJOR.MINOR.PATCH`), the language baseline (`baseline`, free text such
as `UML 2.5.1`) and each capability's contract version.

## 4. Manifest (`profile.json`)

| Key | Required | Meaning |
| --- | --- | --- |
| `id`, `label`, `packageVersion`, `schemaVersion`, `license` | yes | Identity, display name, versions, SPDX licence expression |
| `rootStereotype` | yes | The concrete, non-connection stereotype of a model's root item |
| `files` | yes | `stereotypes`, `diagrams`, `rules`, `notation`, `assets`, `examples`, `libraries`: lists of paths |
| `dependencies` | no | `[{"id", "version"}]`, exact versions |
| `capabilities` | no | `[{"id", "version"}]`, installed capabilities this package uses |
| `entryPoints` | no | `{"diagrams": [...]}`: diagram types offered for new diagrams; default: the package's own |
| `baseline`, `description` | no | Free text |
| `defaultFill` | no | `#rrggbb` (lowercase): the fill of the package's node presentations whose `style` sets no `fill`; default: the theme's neutral fill. Choose a light colour so the default dark text stays legible |

## 5. Dependencies and the lock

A model selects exactly one root profile ([ADR 0015](adr/0015-one-profile-per-model.md)).
Dependencies are ingredients of that profile, not further active profiles. Resolution is offline:
each dependency names an exact version, one version per namespace is allowed, and a second
requirement for another version is `DEPENDENCY_CONFLICT`; the newest available version is never
picked instead. Missing packages are `MISSING_DEPENDENCY`, cycles `DEPENDENCY_CYCLE`.
Capabilities follow the same rule: a closure uses one version of each capability, and two packages
requiring different versions of one capability are `CAPABILITY_VERSION`, because services are
resolved by capability ID in the version the lock pins.

A package sees its own namespace and its dependencies' closures; naming a stereotype of a package
that is in the environment but not among its own dependencies is `NOT_IN_CLOSURE`.

The lock (`ProfileLock`, stored in a model as `profiles/lock.json` in format 2) lists the root,
every package with version, digest and direct dependencies, and every capability with its version,
in canonical order. Its SHA-256 is the **environment digest** that identifies the compiled
environment. Verifying a lock against a repository refuses a package whose digest differs
(`DIGEST_MISMATCH`) or that is absent (`MISSING_PACKAGE`), and a lock that disagrees with the
manifests (`LOCK_INCONSISTENT`).

## 6. Stereotypes

```json
{
  "id": "Service",
  "label": "Service",
  "treeIcon": "S",
  "abstract": false,
  "specializes": ["Element"],
  "properties": [ … ],
  "contains": [{ "role": "services", "targets": ["Service"] }],
  "orderScope": "owner",
  "roles": [ … ]
}
```

`treeIcon` is an optional mark of one to three characters (one or two read best) drawn in the model tree on a tile in the type's diagram fill: the fill of its first presentation, else the package's `defaultFill`, with the mark in a dark shade of the same hue. It is defined per type and is not inherited; omit it to use the standard tree icon. A connection type ignores it and is drawn as a line, dashed when its presentation's line is.

**Properties** have a `key`, `label`, `type`, `multiplicity` (`1`, `0..1` default, `n..m`,
`n..*`), `ordered` (default: true when multi-valued), `default`, `derived`, `derivation`, an editor
`hint` (`multiline`), a `sequence` and, in schema 2, a `role`. A derived property is never stored; its `derivation` names an installed
derived-value capability the package declares (`UNDECLARED_CAPABILITY` otherwise) that computes it
(for example `org.architect.uml.text` for a UML operation's signature). Templates, compartments,
rules and forms read derived values like stored ones; without an implementation the value is
absent.

*Expression derivations (schema 2).* A derivation may instead be `{"expr": e}`, an expression of
the rule language (§9) evaluated with `self` bound to the item, so a qualified name, a count or a
label needs no Java:

```json
{ "key": "qualifiedName", "label": "Qualified name", "type": "text", "derived": true,
  "derivation": {"expr": {"concat": [
    {"join": {"reverse": {"prop": "name", "of": {"ancestors": {"var": "self"}}}}, "with": "::"},
    "::", {"prop": "name"}]}} }
```

The expression is checked like a rule (bound variables, known keys and stereotypes). One budget of
100,000 steps covers a top-level evaluation, including the derivations it reads; text growth is
charged per code point before it is allocated. A derivation that reads a key (`prop`, `follow`,
`referrers`) depends on every expression derivation of that key, and a cycle among them is
`INVALID_DEFINITION` at the derivation that closes it. The result must fit the property: values of
its type (an integer also fits a decimal; a text naming a literal fits an enumeration; an item or
reference fits a reference to its stereotype) and at most its upper bound; nothing is an absent
value. A result that does not fit, or exceeds the budget, is absent, and validation reports
`TYPE_MISMATCH` or `RULE_LIMIT_EXCEEDED` on the item as a semantic warning, so it never blocks an
edit. Derived values stay read-only and unstored.

*Property roles (schema 2).* A property may declare `"role"`: `name`, `label` or `documentation`,
so generic code finds it without assuming its key (a profile may name items by `title` and document
them in `notes`). The **name** is a stored, single-valued text: rename (F2), numbered copies
(`Design copy`), the name a new model's root gets, qualified names (`A::B`) and name paths in the
CLI use it. The **label** is a single-valued text, stored or derived, shown wherever an item is
displayed (tree, search results, MCP `name` fields, a reference in a template); when it is empty
or there is none, the name is shown, then the stereotype's label. The **documentation** is a
single-valued text, stored or derived, edited in the documentation view (read-only when derived) and
searched. A property keyed `name` or `documentation` has that role unless another property of the
stereotype's linearization declares it, so every schema 1 profile keeps working unchanged. A role
is inherited with its property; a redeclaration may not change it (`INCOMPATIBLE_OVERRIDE`). When
two properties of one linearization declare a role, the most specific wins if its declarer
specializes the other's; otherwise, or when one stereotype declares it twice, the stereotype is
`AMBIGUOUS_PROPERTY`. A role on anything but a single-valued text, or `name` on a derived property,
is `INVALID_DEFINITION`. A schema 2 root stereotype without a name is the warning
`ROOT_WITHOUT_NAME`. Types:

| Type | JSON value | Notes |
| --- | --- | --- |
| `"text"`, `"boolean"`, `"integer"`, `"decimal"` | string, Boolean, number | Integers are arbitrary precision; decimals are exact and keep their scale (`1.50`); no exponents |
| `{"enum": [...]}` | string literal | |
| `{"reference": [stereotypes], "onDelete": "restrict" \| "cascade" \| "clear", "onCopy": "keep" \| "copy"}` | UUID string | Targets the listed stereotypes or their specializations (none: any item). Default policies `clear` and `keep`; `copy` copies the referring item along when its target is duplicated, even when it is owned elsewhere (a message enclosed by a copied fragment) |
| `{"structure": "Name", "identified": true, "fields": [properties]}` | object | Identified members carry `"$id"`, a member UUID used by merges and references |

A reference is a different type from a text that contains a UUID: values are decoded against the
descriptors, and one traversal finds every reference at any depth with its path and policy. An
absent value is an absent key; there is no `null`. Defaults may not contain references; derived
properties have no default and are never stored (`DERIVED_STORED`).
Defaults must satisfy multiplicities and nested required fields (`INVALID_DEFAULT`); an absent
field may use its own default, and identified structures receive fresh member IDs when instantiated.

**Sequences.** A `sequence` such as `"{n}"` or `"REQ-{n}"` makes a stored, single-valued text
property without a default an identifier the tool assigns, like a SysML requirement's `id`
(`INVALID_DEFINITION` otherwise, or when the format has no `{n}`, two of them or another brace).
A sequence belongs to the stereotype that first declares the key, and its specializations share
it. Creating an item (by command, recipe or agent) that does not set the property gives it one
more than the highest number any item of the sequence holds in the format, starting at 1; values
outside the format (`R1.1`) are kept as written and never counted. A copy gets a new number too.
Two items of one sequence with the same non-empty value are both reported as `DUPLICATE_VALUE`
(structural), so an edit, import, paste or merge that would reuse an identifier is rejected,
while a model that already has duplicates loads and can be repaired. A recipe may not set a
sequence property (`INVALID_RECIPE`). Numbers are not reserved: deleting the highest-numbered item
frees its number.

**Inheritance.** `specializes` lists general stereotypes; the compiler computes the C3
linearization (most specific first; `INCONSISTENT_HIERARCHY` when none exists) and rejects cycles
(`INHERITANCE_CYCLE`). For each property key the declaration of the most specific declarer wins; it
must specialize every other declarer, otherwise the key is `AMBIGUOUS_PROPERTY` until a more
specific stereotype redeclares it (likewise `AMBIGUOUS_ROLE`, `AMBIGUOUS_CONTAINMENT`).
Declaration order never decides. A redeclaration keeps the cardinality kind and type
kind (`INCOMPATIBLE_OVERRIDE`). It may make a stored value derived, but cannot make a derived value
stored. It may only narrow: a multiplicity within the inherited one, a subset
of enumeration literals, references to the same or more specific targets (`INVALID_NARROWING`). It
may change the default. Forms list properties most general declarer first, each in declaration
order; a redeclaration keeps the position of what it overrides.

**Ownership.** Items form one acyclic storage tree. `contains` lists the containment roles a
stereotype offers and which stereotypes each holds. An item stores `ownerRole` only when its
owner offers more than one role for it (`OWNER_ROLE_REQUIRED`, `OWNER_ROLE_DERIVABLE`); creating
an item, by command or recipe, drops a role its owner does not need. A connection whose owner is
one of its ends needs no containment role (ADR 0009). A role may have a `multiplicity` (default
`0..*`), such as `"multiplicity": "1"` for a UML constraint's specification. An owner holding more
items in a role than it allows is structural (`TOO_MANY_CHILDREN`), so an edit adding one is
rejected; holding fewer than it requires is semantic (`MISSING_CHILD`), so an owner can be created
before its parts. Items count in the role they are stored in, or in the only role their owner
offers them.

**Order scope** (`"owner"`, `"ownerRole"`, or `{"reference": key}` naming a single reference
property such as a message's enclosing interaction) says where order keys are compared. Items of
an ordered stereotype carry an `order` key (`ORDER_REQUIRED`; others may not, `ORDER_NOT_ALLOWED`)
that is unique within its group (`DUPLICATE_ORDER_KEY`). A group is named by its holder, so items
of different stereotypes share one: a message whose `enclosing` is an operand is ordered among the
fragments the operand owns. New items are appended to their group, and an edit that changes an
item's group (a move, a new enclosing fragment) appends it to the new one
([format-v2.md §4](format-v2.md#4-ownership-membership-and-order)).

**View content** (`"viewContent": key`, inherited) names a many-valued reference property, stored
or derived, whose elements a table or matrix scoped to an element of the stereotype lists instead
of its children (with nested elements, what they own too): a SysML view usage's
`exposedElements`. Naming anything else is `UNKNOWN_PROPERTY`.

### Connection roles

A connection is an item with `roles`, in order; the first two are the source and target of a
binary projection. Each role is bound to exactly one of:

| Binding | Endpoint |
| --- | --- |
| `{"id": "client", "owner": [stereotypes]}` | The storage owner, never stored again (ADR 0009); retargeting is a move |
| `{"id": "supplier", "property": "supplier"}` | A reference property; a multi-valued one gives one end per reference (a UML information flow's sources), identified in a view by its target, and moving that end replaces the reference |
| `{"id": "member", "ends": "members", "endpoint": "service", "ownerFirst": false, "min": 2}` | Each member of a list of identified structures, through its reference field; with `ownerFirst` the first end is the owner and its field is not stored |

An ends role's `min` (default 2) may be 0 for a connection whose ends may all be elsewhere (a
SysML connection usage whose definition's end features connect it). The `endpoint` field may be a
list of references, a feature chain: the end is its last reference. Two resolved ends project to an edge; one or more than two to a hub with one spoke per end, each
spoke keeping its role and member ID.

## 7. Notation

```json
{ "id": "Service.box", "for": "Service", "kind": "node", "shape": "rounded-rectangle",
  "size": {"width": 160, "height": 90}, "minimumSize": {"width": 100, "height": 50},
  "style": {"fill": "#e8f1fb", "stroke": "#2f6db5", "border": "solid"},
  "text": [{"template": "«{tier}»", "style": "italic"}, {"template": "{name}", "style": "bold"}],
  "compartments": [{"id": "endpoints", "label": "Endpoints", "property": "endpoints", "template": "{protocol} :{port}{path}"}],
  "symbol": "assets/cloud.svg",
  "accessibility": "Service {name}, tier {tier}" }
```

Node shapes: `rectangle`, `rounded-rectangle`, `ellipse`, `diamond`, `hexagon`, `cylinder`, `note`,
`folder` (a tab at the top left), `box3d` (a box with depth), `actor` (a stick figure, text below),
`bullseye` and `circle-cross` (round, drawn in the centred square), `cross` (an X), `frame` (a name
tab at the top left; its first text line is left-aligned in the tab and any further lines are
centred in its body, as in a UML `ref` frame), `lifeline` (a 40-unit head and a dashed
tail to the bottom), `pentagon` (a box pointing right), `notched` (a box with a notch in its left
side), `hourglass` (drawn at the top, text below, like `actor`), `segmented` (a box divided in
three), `ball` (a closed circle) and `socket` (a half circle, open on the right). A `ball` or
`socket` on its parent's border (§8) is drawn 18 units beyond it on a stem from the border, a
socket opening away from the parent: a UML provided interface's ball and a required one's socket
on their classifier. Text styles are `normal`, `bold`, `italic`, `bold-italic` and `underline`. A
style's `fill` may be `none`, so what lies behind the shape shows (frames); a node without a
`fill` takes the manifest's `defaultFill`. A view's own fill colour comes before both, and a diagram
drawn in black and white (`architect:colors` set to `monochrome`) paints light fills white and dark
ones black. Its `border` may be
`none` (only a border: a line or link cannot be invisible, `INVALID_NOTATION`), so the outline is
not drawn: a UML state's lone region. An empty text line takes
no space. A text line with `"placement": "outside"` is drawn next to the shape, unclipped: below it,
or, for a shape on its parent's border (a `boundary` nesting, §8), beyond that border, so a port's
or pin's name stays readable outside its small square. Lines with `"placement": "corner"` are drawn,
unclipped, in a dashed box over the shape's top-right corner, reaching 10 units beyond it to the
right and above: a UML template's parameters. Without a non-empty corner line there is no box.
Lines with `"placement": "wrap"` are drawn inside the shape below its other lines, left-aligned,
each paragraph (a line of the text) wrapped at word boundaries to the shape's width and the whole
clipped to it: a comment's text. When they do not fit, the editor shows a scroll bar on the shape
while it is the only selection, so the rest can be read; otherwise the text is clipped.

A compartment either lists a multi-valued `property` or, with `children`, the items the stereotype
owns in that containment role, in order (order keys, then ID), each rendered by its template over
the child's properties; `hideEmpty` leaves out a compartment without members.

`links` draw lines from a node to the views of the items it refers to: each names a multi-valued
`property`, either references or identified structures whose single reference field is `to`, with
an optional `label` (a template over the member's fields) at the line's middle and a `line` style.
A member whose item has no view on the diagram draws nothing; one with several views draws a line
to the nearest. The lines belong to the node: they are not views and are not selected apart from
it. A UML collaboration use draws its role bindings this way, dashed and labelled with the role:

```json
"links": [{"property": "roleBindings", "to": "element", "label": "{role}", "line": "dashed"}]
```

A link with `"owner": true` instead of a `property` goes to the view of the item's owner, its
`label` a template over the item's own properties. `sourceEnd` decorates a link at the node and
`targetEnd` at the item it reaches, with the decorations of edges. A UML extension is drawn as its
metaclass, a box whose filled triangle line goes to the stereotype that owns the extension:

```json
"links": [{"owner": true, "label": "{label}", "sourceEnd": "filled-triangle"}]
```

A link with `"self": true` goes to the nearest line or hub showing the item itself, so a connection
shown both as a shape and as a line joins them: the middle of the line, or the hub. Only a connection
stereotype has a line of its own (`INVALID_NOTATION` otherwise); `label` is a template over the
item's properties. A UML association class is drawn as a class box whose dashed line goes to its
association:

```json
"links": [{"self": true, "line": "dashed"}]
```

`stubs` draw, for each item a multi-valued reference `property` names, a short line out of the
node ending in a `ball` or a `socket` (`end`), labelled with that item's name. They leave by the
side away from the parent when the node sits on its parent's border, else to the right, spread
across that side; the node's outside text then turns a quarter so the two do not cross. A UML port
shows its provided interfaces as balls and its required ones as sockets
(`INVALID_NOTATION` when `property` is not a multi-valued reference):

```json
"stubs": [{"property": "provided", "end": "ball"}, {"property": "required", "end": "socket"}]
```

`icon` names a single text property whose value the node draws at its top-right corner, 16 units
high and left of the `symbol` when there is one: SVG markup within the symbol subset below, or a
`data:image/png;base64,` URI of a PNG at most 512 pixels a side. Any other value draws nothing, and
nothing is fetched. UML derives `icon` from the icons of the stereotypes applied to an element
(`INVALID_NOTATION` when `icon` is not a single text property).

`variants` (node and edge) are alternative appearances: each has a `when` rule (the rule language
with `self` bound to the item) and replaces the presentation's `shape`, `symbol`, `style` and
`text` (nodes) or `line`, `sourceEnd`, `targetEnd` and `label` (edges) with those it states; the
first variant that holds applies. A pseudostate is drawn by its kind; a message's arrow by its sort.

`memberEnds` (edges of connections with an `ends` role) gives each line end a `label`, a template
over the member's fields, and `decorations`: a list of `{when, at, decoration}` whose rule sees
`self` (the connection) and `end` (the member); `at` is `end` (this member's line end) or
`opposite` (the other one). At each line end the first decoration that holds replaces the
presentation's own. UML draws a composite association's filled diamond opposite the end whose
`aggregation` is `composite`:

```json
"memberEnds": {"label": "{name} {multiplicity}", "decorations": [
  {"when": {"eq": [{"prop": "aggregation", "of": {"var": "end"}}, "composite"]}, "at": "opposite", "decoration": "filled-diamond"}]}
```

A connection without an `ends` role may show the member ends of a connection it refers to, as a
UML link shows its association's ends: `of` names a single reference property of the item, and the
line's source shows the member at position `sourceMember` (an integer property of the item, often
derived; 1 when absent or out of range) and its target the first other member. The label and
decorations are those above, with `self` bound to the referred connection. Without the reference
the line ends show nothing (`INVALID_NOTATION` when `of` is not a single reference to one
stereotype with an `ends` role, or `sourceMember` not a single integer property):

```json
"memberEnds": {"label": "{name}", "of": "association", "sourceMember": "sourceEnd", "decorations": [...]}
```

A rule that exceeds its budget in a condition does not hold, so a model never stops a diagram
from drawing.
Edges (`"kind": "edge"`) name their `source` and `target` roles (default: the first two), `line`
(`solid`, `dashed`, `dotted`), `sourceEnd` and `targetEnd` (`none`, `arrow`, `open-arrow`,
`triangle`, `filled-triangle`, `diamond`, `filled-diamond`, `circle`, `socket`, `dot` (a filled
dot) and `arrow-dot` (a filled arrowhead touching a filled dot, a UML lost message)), the `hub` shape
for one or more than two ends with its `hubSize` (default 18) and `hubFill` (default: the line
colour), a `label`, a `stroke` colour and a `middle` mark. `middle` breaks a binary line at its
middle with a ball held in a socket, a UML assembly connector: `ball-socket` puts the ball on the
source's half and the socket on the target's, `socket-ball` the reverse, and the label moves above
the socket; a variant may set it, so a UML connector draws it only for an assembly, its ball at
the providing end. A `socket` is a half circle open away from the line, a UML
required interface: where the line ends on an ellipse it wraps the ellipse 4 units out (a provided
interface's ball), elsewhere it is centred on the line's tip. A UML n-ary association is a hollow
diamond, `"hub": "diamond", "hubFill": "#ffffff", "hubSize": 28`; each spoke of a hub shows its
member end's `memberEnds` label at the far end, and the decoration of a rule placed at the `end`
(rules placed `opposite` have no single other end on a hub). Colours are lowercase `#rrggbb`; sizes are positive with at most
two decimals.

Templates substitute `{key}` with a property's display text (a reference shows its target's
`name`; lists join with commas); `{{` and `}}` write braces. A compartment lists the members of a
multi-valued property, its template over the member's fields or `{value}`. Placeholders must name
properties of the stereotype (`UNKNOWN_PROPERTY`). A presentation applies to its stereotype and
its specializations; the most specific is listed first. A `symbol` is an asset of the same package:
SVG without scripts, event handlers, entities, `foreignObject` or external references, or PNG. It
is drawn at the node's top-right corner, 16 units high, or with `"symbolPlacement": "bottom-right"`
at its bottom-right corner (a UML submachine state's composite icon). An SVG symbol may use only `svg` (with a
`viewBox`, or a `width` and `height`), `g`, `path` (all commands, arcs included), `rect` (with
corner radii), `circle`, `ellipse`, `line`, `polyline` and `polygon`, painted with the `fill`,
`stroke` and `stroke-width` attributes (`#rgb`, `#rrggbb`, a few colour names, `none` or
`currentColor`, which is the presentation's line colour); `title`, `desc` and `metadata` are
ignored. Anything else (transforms, `style`, text, gradients, masks) is `UNSUPPORTED_SYMBOL`, so a
symbol never looks different on screen and in an export.

The scene draws a node's text lines centred from the top (centred vertically in ellipses,
diamonds and hexagons without compartments), then each compartment under a separator, with its
label and one line per member; text is clipped to the node. A line runs from its source role's
view to its target role's view through its bend points, ends on the outline of ellipses, diamonds
and hexagons, and carries its label above its middle; a connection with one or more than two ends
is a hub with one spoke per end and its label below. Each view's accessibility label is its
`accessibility` template, else the stereotype label and first text line.

## 8. Diagram types and recipes

```json
{ "id": "ServiceMap", "label": "Service map", "treeIcon": "SM", "owners": ["Landscape"],
  "presentations": ["Team.frame", "Service.box", "DependsOn.line"],
  "palette": [{"label": "Connections", "tools": [{"id": "dependsOn", "label": "Depends on", "recipe": "dependsOn"}]}],
  "recipes": [{
    "id": "dependsOn", "label": "Depends on",
    "inputs": [{"id": "client", "label": "Client", "targets": ["Service"]},
               {"id": "supplier", "label": "Supplier", "targets": ["Service"]}],
    "steps": [{"create": "DependsOn", "as": "dependency", "owner": {"$input": "client"},
               "set": {"supplier": {"$input": "supplier"}}},
              {"place": "dependency", "presentation": "DependsOn.line"}]}],
  "nesting": [{"parent": "Team", "child": "Service", "ownsChild": true}],
  "layout": "free" }
```

A diagram type's optional `treeIcon` is the text in the name tab of the small frame the tree draws for its diagrams; without it the tab shows the frame `kind`. Set it where the frame kind is long or shared by several types (UML: `cd` and `cs` both have a `class` frame). Table and matrix types ignore it: they are drawn as grids, a table's header row in the fill of its first row type.

A recipe declares the existing elements it needs (`inputs`, with eligible stereotypes) and an
atomic sequence of steps. `create` makes an item owned by an input or an earlier step, starting
from the descriptors' defaults; `set` values are JSON decoded against each property's type, in
which `{"$input": id}` and `{"$step": as}` stand, at any depth, for references to an input or to an
item created earlier. A `create` step with `"reuse": true` may be given an existing item of its
stereotype instead (the desktop asks for one, or a new one, before running the tool); later steps
then refer to that item. `place` shows a created item with a presentation the diagram type allows;
`{"place": {"$item": "<id>"}, "presentation": …}` shows an existing library item instead, which
the diagram then holds a view of but never stores or changes (SysML's `start` and `done`): the
compiler checks that a library of the package has the item and that the presentation can show
it, and a diagram shows such an item once.
The compiler checks inputs, owners against containment and roles, every value by decoding it with
stand-in IDs, reference targets, and presentations (`INVALID_RECIPE`, `INVALID_VALUE`,
`TYPE_MISMATCH`, `UNKNOWN_RECIPE_INPUT`, `PRESENTATION_NOT_ALLOWED`). A `create` step's `ownerRole` applies to the
owners that offer it; an owner that does not, but holds the item in exactly one role, holds it
there (a UML class tool on a composite structure diagram nests the class in a class and packages it
in a package or component).

Running a recipe (`Recipes.run`) checks the inputs (`RECIPE_INPUT`), plans the items with new IDs
and member IDs, and validates the model with them added. The outcome is accepted only if it
introduces no value or structural error; the command engine's `RunRecipe` edit applies an
accepted outcome, with its views, as one transaction. Palettes, keyboard creation and drag and drop all run recipes.

`nesting` lets shapes of `child` be drawn inside shapes of `parent` (specializations included); a
model nesting other shapes has the structural finding `NESTING_NOT_ALLOWED`. Only `ownsChild` and
`sets` give nesting a semantic effect, in the same transaction as the drop. `ownsChild` makes the
parent's item the owner (the parent must offer a containment role, or be an owner the child's
connection roles allow: `NESTING_NOT_CONTAINED`);
dragging the shape out changes nothing semantic. `sets` names a stored reference property of
the child that the drop sets to the parent's item, or adds the parent's item to when the reference
is many-valued (`INVALID_NESTING` when there is no such reference or it cannot refer to the
parent). Dragging the shape out of that parent removes the parent's item from it, unless the new
parent sets the same single reference. A UML activity node dropped into a class's lane is assigned
to that class; its owner does not change. A rule with an effect is preferred over a visual-only one. A palette tool used on a shape
draws the recipe's new shapes inside it when the nesting allows.

With `"boundary": true` the child is drawn centred on the parent's border, at the point nearest its
stored bounds: a UML port on its classifier, a pin on its action, a parameter node on its activity,
an entry or exit point on its state machine or state. The stored bounds stay where the shape was
dropped, so dragging it slides it along the border and it follows the border when the parent is
resized. A boundary rule with `ownsChild` applies only to children the parent's item owns, so an
initial pseudostate drawn in a state machine's frame is not moved onto it.

Palette tools bind recipe inputs in order: each click on a shape binds the next input to the
innermost shape whose item it accepts, and an input that only the diagram's owner can satisfy is
bound to the owner without a click. An input declared `"context": true` is bound with the first click.
It first considers layout-provided context regions (innermost first), then shapes under the click,
accepting an item no other input holds, or else the diagram's owner: the package a new class is
drawn in, the operand a new message is drawn in. An operand band supplies context even without a
stored operand view. When nothing fits, it is pointed at like any other input. Keyboard creation
binds the inputs from the selected shapes in selection order.

`frame` draws a frame around everything on the diagram, with a name tab at its top-left corner
headed by `kind` and the diagram's name (`{"kind": "class"}` heads a diagram named Domain
`class Domain`; an empty kind shows the name alone). The frame is not a view: it follows the
content, cannot be selected, and bounds SVG and PNG exports. A diagram type whose owner is drawn
as a frame view (a UML interaction on a sequence diagram) declares none.

`subject` declares one semantic owner and its required outer frame, for example
`{"stereotype":"Interaction","presentation":"Interaction.frame","nameProperty":"name"}`.
Creating a diagram on an item of that stereotype reuses it; otherwise creation makes a subject
under the requested owner, setting its named text property to the diagram name. The diagram is
owned by the subject and its frame is placed in the same undoable transaction. `owners` lists both
the subject and the containers on which creation is offered. The subject must be concrete, its
name property must be stored scalar text, and its presentation must be an allowed node presentation.
A subject diagram requires exactly one top-level view of its owner with that presentation;
views of another subject or its descendants are rejected. References to other subjects are allowed.
`subject` cannot be combined with `frame` or used on tables or matrices. Existing profiles that
omit `subject` retain their existing behavior.

`layout` is `free`, `sequence` or a declared layout capability, which must be installed with a
layout service (`UNSUPPORTED_CAPABILITY` otherwise, at compile time rather than when a diagram
opens). `sequence` is built in: views
drawn with the `lifeline` shape are the lifelines of the interaction that owns their items, laid out
level from their highest stored head; an edge between two lifeline views is a message from its
first end to its second, drawn horizontally at its row, the rows following the messages' order
among their owner's members. Only lifelines' horizontal positions are stored. UML's richer
`org.architect.uml.sequence` capability (fragments, activations, creation and destruction) is the
same layout reading UML interactions. A layout is a scene contract
(`SceneLayout`): it receives the views with their stored geometry and returns where they are
drawn. It may also route the edges it owns (a sequence diagram's messages at their rows) and add
marks to node views (activation bars); text it adds is drawn unclipped, so it may lie beyond the
view (a communication diagram's message labels). A layout may route a connection with a single
end (a UML lost message), which is then drawn as a line along that route rather than as a hub. `contextRegions` exposes item IDs and absolute bounds for
drawn regions that can bind recipe context inputs, in innermost-first order; these regions do not
become selectable node views. Drawing, hit testing, sizing and export all use that result. A layout
that is not installed draws the stored geometry and reports `LAYOUT_UNAVAILABLE`.

### Extending and inheriting diagram types (schema 2)

A schema 2 package may add to a diagram type of a dependency instead of restating it. A diagram file
that has `extend` instead of `id` is an **extension**:

```json
{ "extend": "org.architect.uml:ComponentDiagram",
  "presentations": ["Microservice.box", "Calls.line"],
  "palette": [{"label": "Services", "tools": [{"id": "microservice", "label": "Microservice", "recipe": "microservice"}]}],
  "recipes": [{"id": "microservice", "label": "Microservice", "inputs": […], "steps": […]}] }
```

It may add `presentations`, `palette` groups and tools, `recipes` and `nesting`, and nothing else; it
never removes or replaces. A palette group whose label matches one of the type's adds its tools to
that group. A recipe or tool ID that the type already has is `DUPLICATE_ID`. In models whose closure
holds the extension, the type is the union: its diagrams, palette, `catalog` and MCP `get_catalog`
show the added tools, and a new view of an item takes the most specific stereotype's allowed
presentation, so a `Microservice` is drawn with `Microservice.box`. Models of the base alone are
unchanged, and so are the base package's bytes. Only a dependency's drawn diagram type can be
extended (`UNKNOWN_DIAGRAM_TYPE`, `INVALID_DEFINITION`).

A diagram type with `"inherits": "<diagram type>"` starts from that drawn type's presentations,
nestings, recipes, layout, frame, subject and owners, and adds its own. It declares its own palette,
which may use any inherited recipe; `layout`, `frame` (or `subject`) and `owners`, when given,
replace the base's. The base's layout capability is the base's to declare.

A tool of a schema 2 package may name a recipe of any diagram type it sees as `<diagram type
id>#<recipe id>`, for example `"recipe": "org.architect.uml:ClassDiagram#class"`. The recipe is
copied into the type under that name and checked against it like its own, so the type must show
what the recipe places (`PRESENTATION_NOT_ALLOWED`).

Contributions are applied package by package, dependencies first; within a package, extensions in
file order, then inheriting types. So an inheriting type sees the extensions of its own package
(the `uml-services` *Service architecture* diagram inherits microservices from its extension of the
component diagram) but never those of packages that depend on it. Each contribution is checked from
its own package: what it names must be in that package's dependencies. `ProfileDiff` and profile
upgrades see a changed contribution as a change of the extended type.

### Tables and matrices

A diagram type of `kind` `table` or `matrix` is not drawn. It is another view of the containment
tree, and neither UML nor SysML defines it. It has `id`, `label`, `owners` and its presets. It has
no `presentations`, `palette`, `recipes`, `nesting`, `layout` or `frame`; declaring one of them is
`INVALID_DEFINITION`. `kind` defaults to `diagram`.

```json
{"id": "RequirementsTable", "label": "Requirements table", "kind": "table",
 "owners": ["org.architect.uml:Package"],
 "table": {"rowTypes": ["Requirement"], "recursive": true, "columns": [
   {"id": "name", "label": "Name", "property": "name"},
   {"id": "satisfiedBy", "label": "Satisfied by", "related": "Satisfy", "direction": "incoming"},
   {"id": "notes", "label": "Notes", "custom": true}]}}
```

A table has one row per element of `rowTypes` (or a specialization) under its scope. The scope is
the table's owner unless the user picks another package. With `recursive`, the rows include
elements in nested packages. Rows appear depth-first in tree order. Relationships are rows only when
a row type is a relationship. Each column has exactly one source:

- `property`: the value of a property that every row type has. The user can edit single-valued
  text, number, boolean and enumeration properties in place.
- `related`: the elements at the other end of a relationship stereotype. With `direction`
  `outgoing` (the default) the row is the relationship's source, its first role. With `incoming`
  the row is a target. These cells are read-only.
- `custom`: free text that the user types. It is kept with the table, keyed by row element, and the
  element itself is not changed.

```json
{"id": "SatisfyMatrix", "label": "Satisfy matrix", "kind": "matrix",
 "owners": ["org.architect.uml:Package"],
 "matrix": {"rowTypes": ["Block"], "columnTypes": ["Requirement"],
            "relationships": ["Satisfy"], "recursive": true}}
```

A matrix has row elements and column elements, each taken from a scope like a table's rows. It
marks a cell when one of `relationships` (or a specialization) goes from the row element (its first
role) to the column element. Clicking an empty cell creates the first listed relationship that
accepts both elements: a concrete specialization if the relationship is abstract. Clicking a marked
cell deletes the relationships in it, after the user confirms.

A new table or matrix copies its type's presets into the diagram (format v2,
`architect:table` and `architect:matrix`), so a later change to the profile leaves it as it was.
Users change the scope, nested elements, element types, columns and relationships per instance. The
compiler checks presets:

- a stereotype that is not in the closure is `UNKNOWN_STEREOTYPE`;
- a property column whose key some row type lacks is `UNKNOWN_PROPERTY`;
- a relationship without a source and a target role is `NOT_A_RELATIONSHIP`;
- row or column types that can never sit at the relationship's end are `ROLE_TARGET`;
- a repeated column ID is `DUPLICATE_COLUMN`.

Drawing edits on a table or matrix are rejected as `NOT_GRAPHICAL`. These are adding shapes or
lines and running recipes. A table or matrix is exported as CSV rather than SVG. It is not written
to XMI.

### Text views

A diagram type of `kind` `text` shows the members of its owner as textual notation, printed and
parsed by the capability its `text.notation` names
([ADR 0018](adr/0018-kerml-engine-and-text-notation.md)):

```json
{"id": "TextView", "label": "Text view", "owners": ["Namespace"], "kind": "text",
 "text": {"notation": "org.architect.kerml.text"}}
```

The notation must be one of the package's declared `capabilities` (`UNDECLARED_CAPABILITY`). Like a
table, a text view is not drawn: `presentations`, `palette`, `recipes`, `nesting`, `layout`,
`frame`, `subject`, `table` and `matrix` are `INVALID_DEFINITION`, and drawing edits are
`NOT_GRAPHICAL`. A text view stores only its owner. It opens in the desktop as an editable text
of its owner's members (Apply is one undoable edit), and `export --diagram` writes it as its text,
through the text notation the view names (below).

## 9. Rules

A constraint file:

```json
{ "code": "SERVICE_WITHOUT_ON_CALL", "category": "semantic", "severity": "warning",
  "targets": ["Service"], "rule": {"present": {"prop": "onCall"}},
  "message": "{name} has no on-call team", "fields": ["onCall"] }
```

`category` is `structural` (an edit that introduces the error is rejected; existing problems can be
repaired step by step) or `semantic` (reported; never blocks editing). Severity (`error`,
`warning`) is independent. Instead of `rule`, a constraint may name an installed `capability` that
the package declares; if no implementation is installed the finding `CAPABILITY_UNAVAILABLE` is
reported, the constraint is never skipped. Built-in codes cannot be reused (`RESERVED_CODE`).

*Capability contracts.* A capability's ID and version name a contract: what each constraint,
derivation or policy it implements does, as its constraint's message and the language's
documentation state it. A fix that makes a check do what its constraint documents keeps the
version. A change of intent (a check that reports something else, a derivation that computes
another value) is a new capability version or ID, in a new package version of the language. The
tests are the contract. `CapabilityContractCoverageTest` checks that the diagnostic code of every
capability-backed constraint of a bundled profile is named in Java test source, apart from a listed
set of exemptions that may only shrink. A code appearing in test source does not by itself show
that a test exercises the behaviour, so this guards against untested codes rather than proving
every behaviour is covered. Capabilities
are installed with an Architect release; a custom profile cannot add one, and a custom Java check
needs a source contribution to Architect.

A capability a package declares may also be installed with an *edit policy* (ADR 0018): reviewed
Java that keeps a language rule through any edit. After a transaction's edits and before its
validation, each policy of the model's environment says once which records follow from the change,
and they are written in the same transaction, so desktop, CLI and MCP edits behave alike and the
follow-up is part of the same preview and undo step. KerML's `org.architect.kerml.semantics`
rewrites the names in expressions when their elements are renamed or moved.

A capability may also be installed with a *text notation* (`TextNotation`, ADR 0018), which a
text view names (`"text": {"notation": "<capability>"}`). It prints the members of the view's
scope deterministically, with the range each element was printed at and highlighting tokens, and
reads an edited text back as a change: complete records to write, the IDs to delete, ranged
diagnostics and notes. An unchanged print reads back as no change; a changed text keeps the IDs,
order keys, member IDs and extensions of what it still holds (a rename keeps the ID), and what the
scope held and the text no longer does is deleted. `architect-commands` applies the change as one
`ImportItems` transaction with deletions, refused when the text has errors.

**Semantics.** A rule is evaluated for each item of a target stereotype (or a specialization),
bound to `self`. Every expression yields a sequence of items and values. A rule holds only when it
yields exactly the single value `true`.

| Expression | Yields |
| --- | --- |
| `"text"`, `12`, `1.5`, `true` | That constant |
| `{"var": "self"}` | A bound variable (`self`, or a quantifier's or closure's `as`) |
| `{"prop": "key", "of": e}` | The values of property or structure field `key` of each member of `e` (default `self`); lists are flattened in stored order; absent values yield nothing |
| `{"follow": "key", "of": e}` | The items the references in `key` point to (dangling ones yield nothing) |
| `{"referrers": "key", "of": e}` | Items whose property or field `key`, at any depth, refers to a member of `e` |
| `{"owner": e}`, `{"ancestors": e}`, `{"children": e}` | The owner; all owners, nearest first; the owned items |
| `{"children": e, "role": "guard"}` | The items owned in that containment role (stored, or the only role the owner offers them); the role must be declared in the visible closure (`UNKNOWN_ROLE`) |
| `{"items": "S"}` | All items of stereotype `S` or its specializations, by ID |
| `{"isA": "S", "of": e}` | Whether `e` is one item (or reference) of `S` or a specialization |
| `{"count": e}`, `{"length": e}` | The number of members; the code-point length of one text |
| `{"present": e}`, `{"unique": e}` | Whether `e` is not empty; whether no two members are equal |
| `{"contains": [c, e]}` | Whether the single value `e` equals a member of `c` |
| `{"eq"\|"ne"\|"lt"\|"le"\|"gt"\|"ge": [a, b]}` | A comparison of two single values |
| `{"and": [...]}`, `{"or": [...]}`, `{"not": e}`, `{"implies": [a, b]}` | Boolean logic, short-circuiting |
| `{"select": e, "as": "x", "where": p}` | The members of `e` for which `p` holds |
| `{"all"\|"any": e, "as": "x", "satisfies": p}` | Whether `p` holds for all (true for none) or any member |
| `{"closure": e, "as": "x", "step": s}` | Everything reachable from `e` by repeating `s`; a starting member is included only if a cycle reaches it again |
| `{"concat": [a, b, …]}` (schema 2) | One text joining the operands; each yields nothing (contributing nothing) or one text, literal (its name), number (its stored form, `1.50`) or Boolean; anything else (an item, several values) makes the result empty |
| `{"join": e, "with": ", "}` (schema 2) | One text joining the members of `e`, scalars as for `concat`, separated by `with` (default empty) |
| `{"reverse": e}`, `{"first": e}` (schema 2) | The members in reverse order; the first member, or nothing |
| `{"if": c, "then": a, "else": b}` (schema 2) | `a` when `c` holds, otherwise `b`; only the chosen branch is evaluated |
| `{"add"\|"sub"\|"mul": [a, b]}` (schema 2) | Exact arithmetic on two single numbers: an integer when both are, otherwise an exact decimal; nothing when either side is not one number. There is no division or number formatting |

*Absent values.* There is no null: an absent value is an empty sequence. A comparison is false when
either side is not exactly one value, so both `eq` and `ne` are false for an absent value; test it
with `present`. *Numbers* compare by value (`2 = 2.0`, `1.5 = 1.50`); texts and enumeration
literals compare by name in code-point order, so a literal equals the text of its name; items and
references compare by ID, and a reference equals its target. Booleans compare only for equality.
*Order* is deterministic: stored order for list values, ID order for items. *Limits:* a rule has at
most 512 expression nodes (`RULE_TOO_COMPLEX`); each evaluation for one item has a budget of
100,000 steps, charged for evaluated expressions, scanned values and produced members
(including intermediate collections). Collection growth is charged before allocation, and exceeding it reports
`RULE_LIMIT_EXCEEDED` (category of the constraint, severity error). The whole-model queries
`items` and `referrers` are answered from an index of the model built once per validation run:
each costs one step plus one per item it yields, never a step per item of the model, so a rule's
cost does not grow with unrelated content and a large valid model does not report
`RULE_LIMIT_EXCEEDED` because of its size. (Before this, both scanned the model for each
evaluated item; a rule that passed then still passes, and one that exceeded its budget only
because of the model's size now reports its real result.) A rule over `items` evaluated for every
item of a stereotype (uniqueness of names, for example) is still quadratic in that extent; the
compiler warns about such a rule (`RULE_SCANS_MODEL`, in both schema versions) and points to the
model-scoped form below. The compiler checks that variables are bound, keys and stereotypes exist
in the package's visible closure, and that `follow`/`referrers` keys are references.

**Model-scoped uniqueness (schema 2).** A constraint with `"scope": "model"` has a `modelRule`
instead of a `rule` or `capability` (`INVALID_DEFINITION` otherwise; `scope` defaults to `item`):

```json
{ "code": "TEAM_NAME_UNIQUE", "category": "semantic", "severity": "error",
  "targets": ["Team"], "scope": "model",
  "modelRule": {"uniqueBy": {"prop": "name"}, "within": {"owner": {"var": "self"}}},
  "message": "{name} is used by another team", "fields": ["name"] }
```

`uniqueBy` and the optional `within` are expressions evaluated once for each target item with
`self` bound, each under the ordinary per-item budget. The targets are grouped by the pair of
results using the rule language's equality (so `2` and `2.0` are one key; `within` compares as a
whole sequence and is one group per model when omitted). Every member of a group of two or more
gets one finding with the constraint's code, on that item, so an edit is rejected for a duplicate it
introduces while a model with duplicates loads and can be repaired. A target whose `uniqueBy` is
empty is not grouped (an empty text is a value); one with more than one value is `INVALID_VALUE`
on that item. `items`, `referrers` and `closure` are rejected inside both expressions
(`INVALID_RULE`), so the pass is one bounded evaluation per target and linear in the extent;
exceeding a budget reports `RULE_LIMIT_EXCEEDED` on that item. An item whose evaluation exceeded
the budget both before and after an edit is not counted as newly broken, as for item rules.

## 10. Diagnostics

Definition problems have the path `<package>@<version>/<file>#<JSON pointer>`; model findings the
value path inside the item (`endpoints[1].port`) and the item ID.

| Stage | Codes |
| --- | --- |
| Package | `MISSING_PACKAGE`, `UNREADABLE_PACKAGE`, `MISSING_FILE`, `UNLISTED_FILE` (warning), `DUPLICATE_FILE`, `PATH_CASE_COLLISION`, `UNSAFE_PATH`, `FILE_TOO_LARGE`, `PACKAGE_TOO_LARGE`, `INVALID_FILE_TYPE`, `INVALID_ASSET`, `UNSAFE_ASSET`, `INVALID_JSON`, `NON_CANONICAL` (warning), `UNSUPPORTED_SCHEMA_VERSION`, `RESERVED_NAMESPACE`, `DUPLICATE_PACKAGE` |
| Shape | `INVALID_DEFINITION`, `UNKNOWN_KEY`, `MISSING_KEY`, `INVALID_ID`, `INVALID_VERSION`, `INVALID_MULTIPLICITY`, `UNKNOWN_TYPE`, `INVALID_DEFAULT`, `DUPLICATE_PROPERTY`, `UNKNOWN_EDITOR_HINT` (warning), `INVALID_RULE`, `RULE_TOO_COMPLEX`, `INVALID_NOTATION` |
| Dependencies and lock | `MISSING_DEPENDENCY`, `DEPENDENCY_CONFLICT`, `DEPENDENCY_CYCLE`, `DIGEST_MISMATCH`, `LOCK_INCONSISTENT`, `INVALID_LOCK` |
| References | `UNKNOWN_STEREOTYPE`, `NOT_IN_CLOSURE`, `FOREIGN_NAMESPACE`, `DUPLICATE_ID`, `UNKNOWN_PROPERTY`, `UNKNOWN_ROLE`, `UNKNOWN_PRESENTATION`, `UNKNOWN_RECIPE`, `UNKNOWN_RECIPE_INPUT`, `UNKNOWN_ASSET`, `UNKNOWN_DIAGRAM_TYPE`, `UNBOUND_VARIABLE`, `RESERVED_CODE` |
| Inheritance | `INHERITANCE_CYCLE`, `INCONSISTENT_HIERARCHY`, `AMBIGUOUS_PROPERTY`, `AMBIGUOUS_ROLE`, `AMBIGUOUS_CONTAINMENT`, `INCOMPATIBLE_OVERRIDE`, `INVALID_NARROWING` |
| Semantics of definitions | `INVALID_LIBRARY`, `INVALID_NESTING`, `INVALID_ROLE`, `INVALID_ORDER_SCOPE`, `INVALID_ENUMERATION`, `ROOT_STEREOTYPE`, `INVALID_TEMPLATE`, `INVALID_RECIPE`, `INVALID_VALUE`, `TYPE_MISMATCH`, `ABSTRACT_STEREOTYPE`, `PRESENTATION_NOT_ALLOWED`, `NESTING_NOT_CONTAINED`, `UNSUPPORTED_SYMBOL`, `NOT_A_RELATIONSHIP`, `DUPLICATE_COLUMN`, `RULE_SCANS_MODEL` (warning), `ROOT_WITHOUT_NAME` (warning) |
| Capabilities | `UNSUPPORTED_CAPABILITY`, `CAPABILITY_VERSION`, `UNDECLARED_CAPABILITY` |
| Model values (category value) | `UNKNOWN_STEREOTYPE`, `ABSTRACT_STEREOTYPE`, `UNKNOWN_PROPERTY`, `MISSING_VALUE`, `TYPE_MISMATCH`, `UNKNOWN_LITERAL`, `NOT_A_LIST`, `MULTIPLICITY`, `MEMBER_ID`, `DERIVED_STORED`, `OWNER_DERIVED_STORED`, `OWNER_ROLE_DERIVABLE`, `RECIPE_INPUT` |
| Model structure (category structural) | `DANGLING_REFERENCE`, `REFERENCE_TARGET`, `DUPLICATE_MEMBER`, `DUPLICATE_VALUE`, `ROLE_TARGET`, `ROLE_ENDS`, `MISSING_OWNER`, `ROOT_OWNED`, `DANGLING_OWNER`, `OWNER_NOT_ALLOWED`, `OWNER_ROLE_REQUIRED`, `INVALID_OWNER_ROLE`, `TOO_MANY_CHILDREN`, `OWNERSHIP_CYCLE`, `LIBRARY_ITEM_CHANGED` |
| Model structure (category semantic) | `MISSING_CHILD` |
| Diagrams and views (category structural) | `MISSING_ROOT`, `UNKNOWN_DIAGRAM_TYPE`, `DIAGRAM_OWNER_MISSING`, `DIAGRAM_OWNER_NOT_ALLOWED`, `VIEW_ITEM_MISSING`, `UNKNOWN_PRESENTATION`, `PRESENTATION_MISMATCH`, `PRESENTATION_NOT_ALLOWED`, `INVALID_PARENT`, `VIEW_CYCLE`, `NESTING_NOT_ALLOWED`, `NOT_A_CONNECTION`, `EDGE_ENDPOINT_MISSING`, `EDGE_ENDPOINT_MISMATCH`, `EDGE_ROLE`, `DUPLICATE_EDGE_END`, `ATTACHMENT_CYCLE` |
| Tables and matrices (category semantic, warnings) | `VIEW_INVALID`, `VIEW_SCOPE_MISSING`, `VIEW_TYPE_UNKNOWN`, `VIEW_COLUMN_INVALID` |
| Constraint evaluation | the constraint's code, `RULE_LIMIT_EXCEEDED`, `CAPABILITY_UNAVAILABLE` |

## 11. Libraries

A library file holds model items that every installation shares under the same IDs, such as UML's
primitive types and standard profile:

```json
{ "id": "PrimitiveTypes", "label": "UML primitive types", "description": "…",
  "items": [
    {"id": "6fb4a6cd-…", "stereotype": "org.architect.uml:Package", "properties": {"name": "PrimitiveTypes", "visibility": "public"}},
    {"id": "9dfa3b1a-…", "ownerId": "6fb4a6cd-…", "stereotype": "org.architect.uml:PrimitiveType", "properties": {"name": "Integer", …}}]}
```

`id` is qualified with the package's namespace (`org.architect.uml:PrimitiveTypes`). Items are the
canonical item records of a model ([format-v2.md](format-v2.md)), owners listed before what they
own. A top-level item has no `ownerId`, `ownerRole` or `order`: it takes them from where the
library is added. A nested item of an ordered stereotype without an `order` follows its earlier
siblings. The compiler decodes every item against the compiled stereotypes and reports
`INVALID_LIBRARY` (a misshapen record, an owner that is not an earlier item of the library, a
top-level item with an owner role or order), `ABSTRACT_STEREOTYPE`, `NOT_IN_CLOSURE`,
`DERIVED_STORED`, `DUPLICATE_ID` (across all libraries), `OWNER_NOT_ALLOWED`,
`INVALID_OWNER_ROLE` and `DANGLING_REFERENCE` (a reference to anything but an item of a library
the package sees). Defaults are not applied: an item states every value it needs.

A library with `"resident": true` is not added to models. The environment supplies its items to
every model of its profile and of profiles that depend on it, so a model references them by ID
without copying them (ADR 0018). A model finds a resident item like its own, for references,
names, forms and diagrams that show it. It never stores one, and its item list, saves, diffs,
merges, searches and tables leave them out. Editing, deleting or nesting under a resident item is
rejected as `LIBRARY_READ_ONLY`, `AddLibrary` refuses a resident library (`LIBRARY_RESIDENT`), and
a model item with a resident library item's ID is `LIBRARY_ITEM_CHANGED`. An upgrade to a version
without a referenced resident item is blocked by the dangling reference.

A model **adds** a library once (`AddLibrary`; the desktop's *Model › Add Library*, MCP
`add_library`; the catalog lists `libraries`): its items are copied under their library IDs, the
top-level ones under the chosen owner. References to them then resolve like any other. The copy is
not editable model content: an item with a library ID whose stereotype, values or (below the top
level) owner differ from the definition, or an item added inside a library item, is the
structural finding `LIBRARY_ITEM_CHANGED`, so such an edit is rejected. Deleting a library's
top-level item removes the library. Interchange adapters may refer to library items as standard
documents instead of writing them (UML's XMI writes `PrimitiveTypes.xmi#String`).

## 12. Not yet in the schema

Layout, constraint and derived-value capabilities are
installed with bundled UML; UML XMI and diagram interchange are implemented in its adapter.

Capabilities are installed with an Architect release: a custom profile can declare only those that
ship, and a custom Java check or derivation needs a source contribution to Architect. Loading
capabilities from a plug-in directory is future work and needs its own ADR. The Java share of the
bundled languages is listed in
[standards/capability-constraints.csv](standards/capability-constraints.csv): one row per
capability-backed constraint with its capability, version and the reason it needs Java, kept
complete by `CapabilityContractCoverageTest`. A constraint moves to a rule file only when a new
version of its package is cut anyway; the rows marked as candidates are the first to move.

## 13. Bundled profiles

Profiles in the reserved `org.architect` namespace ship with Architect: `org.architect.uml` (UML 2.5.1),
`org.architect.sysml1` (SysML 1.7, derived from UML), `org.architect.kerml` (KerML 1.0) and
`org.architect.sysml2` (SysML 2.0, built on KerML); see the [SysML design](sysml-design.md). `init --profile org.architect.uml`
(or a SysML profile) and the desktop's *New Model…* create a
model with the newest bundled version. A model pins a copy of the package, like any other. A copy
of a reserved package inside a model is accepted only when its digest is that of a package this
Architect bundles. Anything else is `UNKNOWN_BUNDLED_PACKAGE`, so nothing else can claim the
namespace and a bundled package is never substituted. Adding them is a schema change that the compiler reports for older
Architect versions as `UNSUPPORTED_SCHEMA_VERSION` or `UNKNOWN_KEY`, never by silently ignoring
content.

## 14. Extending a bundled profile

A custom profile that depends on a bundled profile and specializes its stereotypes is an
**extension** (see [samples/profiles/uml-services](../samples/profiles/uml-services)). It inherits
the base's rules, Java checks, derived values, notation, layouts and libraries for its
specializations, and the base's file formats: UML XMI for extensions of UML (and bundled SysML 1),
SysML text, XMI and `.kpar` for extensions of SysML 2. An exported file holds a specialized item as
its base kind and reports the extension's types and values as losses.

**What an extension may reference.** These identifiers of a bundled profile are its extension
surface:

- stereotype IDs, including abstract ones, as `specializes` targets, containment and role targets,
  rule targets and recipe steps;
- property keys and their types, in rules, templates, compartments, columns and recipe values;
- containment roles and connection role IDs;
- presentation IDs and diagram type IDs, in an extension's own diagram types, `extend` and
  `inherits` (schema 2);
- recipe IDs of diagram types, through `inherits` and `<diagram type>#<recipe>` tools (schema 2);
- library IDs;
- capability IDs and versions, by naming base presentations, layouts and checks.

**What a release guarantees.** Within one major version, a bundled release neither removes nor
changes incompatibly anything on that surface: no stereotype, property, role, presentation or
diagram type is removed or renamed, and no property becomes required or narrower. Each bundled
module has a test that compares its consecutive releases with `ProfileDiff` and fails on such a
change (`*ReleaseCompatibilityTest`); accepted exceptions are listed, with the reason, in the
module's `release-compatibility.txt`. Additions (new stereotypes, properties, presentations,
recipes) and presentation changes may come in any minor release. The test does not yet catch a
removed recipe: `ProfileDiff` rates any change to a recipe list as additive, so a release that
drops a recipe an extension names (`<type>#<recipe>`) or inherits would pass it
([ADR 0019](adr/0019-definition-schema-2.md)).

**Moving to a new base.** A dependency names an exact version, so an extension keeps working on
the release it was written for while Architect retains it. `profile validate` and the desktop's
*Validate Profile Folder…* note when a newer version of a bundled dependency is bundled. `profile
rebase <dir> --base <id>@<version> [--output <dir>]` compiles a copy against the new base and either
reports that it compiles unchanged, with the version the copy should take, and writes it with
`--output`, or lists each broken reference with its file and JSON pointer, followed by the base's
changes that can break extensions. The `setDependency` edit (`{"op": "setDependency", "id": …,
"version": …}`) does the same in an edit file for `project edit-profile` and in MCP
`edit_profile`.

**Using an extension on existing models.** A model changes to an extension of its profile, or back
to the base, with *Model › Change Profile…*, `profile upgrade <model> --to <profile-dir|id>` or MCP
`plan_profile_upgrade`/`apply_profile_upgrade` with `profile`; *Edit › Change Type…* (MCP `retype`)
turns existing items into the extension's types and back ([user guide §8](user-guide.md#8-models-with-a-custom-profile)).
