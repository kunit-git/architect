# Changelog

Changes to Architect after its first public release. The [release information](release.md)
describes artifacts, requirements and capabilities.

## 0.1.1

Patch update to 0.1.0.

### Fixed

- **Another model's element on a diagram shows its properties.** Selecting a view of an element
  from another model of the project (marked ↗) left the properties panel empty. The panel now
  shows the element view-only, as its own model holds it: its values as plain text and
  checkboxes that cannot be changed, with no edit buttons. **Open in <model>** opens its own model
  to edit it there ([projects](projects.md#on-diagrams)).
- **Find Usages works on another model's element.** On such an element, Find Usages did
  nothing. It now lists this model's usages (for example a local element that specializes it),
  then the usages in every other model of the project, including the element's own model
  ([projects](projects.md)).
- **Find Usages sees unsaved edits in the other open models.** Usages in a model open beside the
  current one were listed only once that model was saved. Find Usages now searches open models
  as they are, unsaved edits included, in the desktop and through MCP; models that are not open
  are read as saved. Validation still sees other models as saved.
- **Another model's elements cannot be changed from this model.** Edits that name one (set,
  move, retype, delete, reorder, duplicate, or creating an element inside it) were already
  refused, but only as `NOT_FOUND`; they are now rejected as `FOREIGN_READ_ONLY`, naming its
  model. A new element or an imported record given such an element's ID is now refused too:
  before, it became a local copy that replaced the original in this model. This applies to the
  desktop, MCP change sets and imports alike ([projects](projects.md)).
- **Find Usages lists diagrams that show an element through another one.** A diagram showing a
  part or port typed by the element, an instance of it, or a box whose compartment lists such an
  attribute was missing from the usages: only views of the element itself counted. It is now
  listed with how it shows the element ("shows it as the type of attribute 'pay'"), in this
  model and in the project's other models. MCP `find_usages` gives these as `diagramsThrough`
  and as `through` in `otherDiagrams` ([user guide](user-guide.md), [MCP reference](mcp.md)).
- **MCP `find_usages` accepts another model's element** that the model references or shows,
  instead of answering `NOT_FOUND`. The result names the element's model in `fromModel`, and
  `otherModels` and `otherDiagrams` include that model's own usages ([MCP reference](mcp.md)).

## 0.1.0

First public release.
