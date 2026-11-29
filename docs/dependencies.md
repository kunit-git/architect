# Dependency and license review

The exact runtime artifact coordinates, SHA-256 digests and upstream source URLs are
in [runtime-dependencies.json](runtime-dependencies.json). Per-artifact license and
notice text is committed in `architect-cli/src/main/resources/META-INF/architect/licenses`
and bundled in the release JAR. Architect's own code uses the [Apache License 2.0](../LICENSE).
The [model-library notices and sources](../third-party/sysml-model-libraries/README.md)
cover the generated KerML and SysML library data, including copies in frozen profile packages.

| Runtime family | Purpose | License choice |
| --- | --- | --- |
| MCP SDK 2.2.0 | Protocol lifecycle, transports and schemas | MIT |
| Jackson 3.2.4 / annotations 2.22 | SDK JSON and schema processing | Apache-2.0; additional embedded parser notices preserved |
| NetworkNT validator 3.0.8 / itu 1.14.0 | Tool JSON Schema and format checks | Apache-2.0 |
| SnakeYAML Engine 3.0.1 | Transitive schema support | Apache-2.0 |
| Reactor 3.9.0 / Reactive Streams 1.0.4 | SDK transport pipeline | Apache-2.0 / MIT-0 |
| JSpecify 1.0.0 | SDK nullability annotations | Apache-2.0 |
| Jetty 12.1.14 | Embedded loopback Servlet HTTP server | Apache-2.0 option; Jetty notice included |
| Jakarta Servlet API 6.0.0 | SDK servlet contract | EPL-2.0 option; exact unmodified source linked in notice |
| SLF4J 2.0.17 | Diagnostics to stderr | MIT |
| RSyntaxTextArea 3.5.4 | Desktop text view editor (highlighting, squiggles) | BSD-3-Clause |

Two versions are pinned in the root `pom.xml` instead of taken from the MCP SDK:

- **Jackson** (`jackson.version`, the `tools.jackson:jackson-bom`): one minor version for core,
  databind and YAML. SDK 2.2.0 asks for databind 3.1.8 while its schema validator 3.0.8 asks for
  3.2.1, which would mix minor versions; 3.2.x also matches the annotations 2.22 the SDK uses.
  Keep at least 3.2.3, which fixes GHSA-7hhh-6rmp-j9qf and GHSA-wv8q-qhhj-9h54.
- **Reactor** (`reactor.version`): the GA release in place of the 3.9.0-RC1 the SDK depends on.

Recheck both when the SDK is upgraded: drop a pin once the SDK's own versions agree.

No selected runtime artifact needs a platform-specific native companion or an external
installation. Test/build tooling (JUnit, Maven, formatter, JaCoCo) is not shipped.
The dependency selection is a technical/license inventory, not a legal opinion or
completed vulnerability audit. Review vulnerability advisories, source availability,
and notices on upgrades and before distributing a release.

When updating versions, run `./mvnw package dependency:copy-dependencies -DincludeScope=runtime`,
review `architect-cli/target/dependency`, update the inventory and original notices,
and run `python3 scripts/check-dependencies.py`. CI checks hashes against that inventory.
Keep upstream license text verbatim, even where it differs from repository formatting.

Sources: [MCP SDK](https://github.com/modelcontextprotocol/java-sdk),
[Jetty licensing](https://jetty.org/docs/jetty/12.1/index.html),
[Jakarta Servlet source/license](https://github.com/jakartaee/servlet/tree/6.0.0-RELEASE),
[Reactive Streams license](https://github.com/reactive-streams/reactive-streams-jvm/blob/v1.0.4/LICENSE).
