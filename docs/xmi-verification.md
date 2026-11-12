# XMI interoperability verification

## Implementation plan

1. Pin an independent Eclipse UML2 consumer and its dependencies, isolated from the
   application. Export a valid semantic fixture, load the unchanged document, resolve its
   references, validate it and assert the expected UML semantics in the independent object model.
2. Exercise the metamodel validator with valid and deliberately invalid documents. Add a
   strict assertion for complete fixtures while retaining support for models under construction.
3. Require verification resources in CI and retain exported XMI and consumer diagnostics as
   evidence. Missing resources must fail the required gate.
4. Record the checks and their limits, run the focused tests and the full Maven verification.

The target claim is evidence for the tested UML 2.5.1/XMI 2.5.1 exports, not certification of
every possible model or every vendor. Semantic model interchange and UMLDI presentation
interchange need separate evidence. Architect's existing broad feature corpus includes
incomplete models and must not be described as a corpus of semantically valid UML models.

## Running the gate

From the repository root (Java 25, the repository's Maven wrapper, and Python 3):

```sh
python3 scripts/standards.py fetch --standard UML --metamodels-only
python3 scripts/xmi/fetch.py
./mvnw -pl architect-interchange-uml -am verify -Darchitect.xmi.required=true
```

Run `clean` **before** fetching: the root `target` directory holds the downloaded resources.
The default local build may skip resource-dependent tests when the resources are absent;
the required gate fails instead. CI runs this gate on Linux, macOS and Windows as part of
the full build. The standards and consumer JARs are SHA-256 checked before use. The Python
fetchers check pinned sizes and hashes, reuse verified downloads, and fail on a changed download.
`python3 scripts/xmi/fetch.py --check` verifies the consumer offline.

The consumer is the [Eclipse UML2 5.6.1 release](https://download.eclipse.org/modeling/mdt/uml2/builds/release/5.6.1/),
with UML bundle `5.6.0.v20260601-1345` and pinned EMF dependencies. Exact URLs, sizes and hashes
are in [scripts/xmi/artifacts.json](../scripts/xmi/artifacts.json). These dependencies are only
on the separate consumer JVM's classpath; they are not Maven runtime dependencies or part of
the application JAR. Only the listed, verified JARs are used, even if other JARs exist in the cache.

## What the independent consumer does

`XmiInteroperabilityIT` writes the actual `UmlXmi.export()` bytes to disk. It then invokes
`scripts/xmi/EclipseXmiVerifier.java` using Java's source-file launcher. That process has no
Architect classes, importer or model implementation on its classpath.

For each positive fixture it requires:

- No export loss report, structural metamodel problems or missing required values.
- No consumer load errors or warnings, unresolved proxies, or unknown UML features.
  Opaque `xmi:Extension` content and `xmi:Documentation` are explicitly permitted.
- No warnings/errors from Eclipse's `Diagnostician` for the imported UML model.
- The expected objects and semantics in the imported object graph, rather than XML equality.

The semantic fixture checks package ownership and counts, abstract flags, class inheritance,
property types and visibility, multiplicity, ordered operation parameters, shared reference
identity, association member ends and opposites, and Unicode/XML-escaped documentation.
It is also loaded after removing Architect extensions, with the same semantic assertions.
The library fixture checks an externally referenced primitive and the applied standard `Entity`
stereotype. The custom-profile fixture checks the profile application, extension to `Class`,
stereotype application and string tag value.

The consumer configuration is explicit:

- Eclipse's OMG reader advertises the UML `20131001` namespace. The harness registers
  `20161101` with Eclipse's UML metamodel and registers the standard-profile namespace.
  It does not rewrite namespaces in the file.
- OMG library/metamodel URIs resolve to the corresponding libraries bundled with Eclipse.
  The separate metamodel validator checks href fragments against the pinned OMG originals.
- For a custom profile, Eclipse first reads the declaration, builds its Ecore definition with
  `Profile.define()`, registers it, then reloads the **unchanged** file. This is consumer setup,
  not evidence that a default, unconfigured Eclipse installation handles arbitrary profiles.
- The consumer forbids network resource loading; unresolved external dependencies fail.

Negative controls alter a class name or tag value, introduce a dangling reference or unknown
attribute, and give an operation two return parameters. The latter remains structurally valid
XMI but must fail Eclipse's UML semantic validator. Tests require the intended diagnostic,
so a consumer startup or compilation failure cannot count as a successful negative control.

## Serialization audit and evidence

This is an implementation audit of the rules exercised by the gate, not an exhaustive
certification of [XMI 2.5.1](https://www.omg.org/spec/XMI/2.5.1) or
[UML 2.5.1](https://www.omg.org/spec/UML/2.5.1).

| Obligation | Evidence | Scope |
| --- | --- | --- |
| XML parsing and ID syntax/uniqueness | `XmiRoundTripTest`, `XmiReviewRegressionTest.assertIdentifiers`, duplicate-ID negative fixture | Sample and regression exports |
| Concrete metaclasses, inheritance and property names | `XmiSchema`, `XmiSchemaNegativeTest` | Pinned UML, UMLDI, DI and DC metamodels |
| Containment and reference serialization; derived/container properties | Metamodel checks and malformed composite/derived-property controls | Structural rules, not all UML constraints |
| Primitive/enumeration values and upper bounds | Invalid Boolean, visibility, numeric geometry and excessive-reference controls | Metamodel-declared properties |
| Required values | `assertComplete`, incomplete-association control | Complete interoperability fixtures; draft corpora stay permitted |
| Local and external reference resolution/type | Missing and wrong-type reference controls; independent resolution | Known pinned external resources |
| Profiles and applications | Profile-isolation/base-property controls; independent standard/custom-profile fixtures | Exercised profiles and tag types |
| Writable-property coverage | `XmiMetamodelTest` | Existing broad corpus and documented alternative representations |
| UML semantic constraints | Independent `Diagnostician`; two-return-parameter control | Constraints actually implemented by the pinned Eclipse validator |
| UMLDI | Existing fourteen-family exports, metamodel validation and geometry/reference negative controls | No independent diagram consumer or rendering assertion |

The new checks exposed and corrected the standard-profile root href (`#_0`, not
`#StandardProfile`), and library stereotype hrefs omit the nonexistent `StandardProfile-`
prefix. External references now carry their concrete `xmi:type`, including metaclass imports,
so Eclipse can construct correctly typed proxies. The validator now checks external target
types, lower bounds greater than one, and declared stereotype base properties. Document-local
profile definitions no longer leak into subsequent validations.

CI uploads `architect-interchange-uml/target/xmi-interoperability/` alongside the test reports.
It contains positive and mutated XMI files, individual consumer logs, and the consumer manifest.
These are reproducible evidence for the fixtures; the deliberately invalid files are named
`changed-*`, `dangling`, `invalid-uml`, and `unknown-feature`.

## Remaining boundaries

The gate demonstrates semantic interoperability for these fixtures and this pinned, configured
consumer. It does not claim every UML constraint is evaluated: Eclipse's validator is not a
complete OCL/prose conformance oracle, and the custom metamodel checker is not a complete
XMI schema-production implementation. Tag-type combinations beyond the exercised fixtures,
arbitrary external profiles/documents, other XMI serialization choices and interactions between
all UML constructs still need additional cases.

UMLDI remains a separate evidence boundary. The existing tests and new negative controls
check its structure against the OMG metamodels; they do not show that a second tool renders
the exported diagrams. A diagram consumer and checks of imported shapes, edges, labels and
geometry are required before making that claim. Vendor-specific acceptance claims similarly
require tests with named tool versions.
