# KerML and SysML model libraries

Architect distributes the Kernel and SysML standard and domain libraries as generated JSON in the bundled profiles and their frozen versions. The library models and their generated representations are distributed under the GNU Lesser General Public License, version 3. The package manifests describe the license for Architect’s profile definitions. The third-party library data carries the terms in this directory.

The `KerML-1.0/` and `SysML-2.0/` directories contain the ten input archives published by OMG. Each `.kpar` is a ZIP containing editable `.kerml` or `.sysml` source. The 94 model source files correspond to the Systems Modeling project’s April 2025 release. Architect converts the models to JSON, assigns record identifiers and resolves references. The release JAR includes this directory under `META-INF/architect/third-party/sysml-model-libraries/`.

[Upstream source and licensing statement](https://github.com/Systems-Modeling/SysML-v2-Release/tree/cf42294fe178afca2401e485e0e83268b38269d7#licensing) · [GNU LGPL v3](COPYING.LESSER) · [GNU GPL v3](COPYING)

- Copyright © 2019-2021 California Institute of Technology (Jet Propulsion Laboratory)
- Copyright © 2019-2023 DEKonsult
- Copyright © 2019-2021 IncQuery Labs Ltd.
- Copyright © 2019-2023 Intercax LLC
- Copyright © 2019-2021 Itemis
- Copyright © 2019-2021 Maplesoft (Waterloo Maple, Inc.)
- Copyright © 2019-2023 Mgnite Inc.
- Copyright © 2019-2023 Model Driven Solutions, Inc.
- Copyright © 2019-2023 SAF Consulting
- Copyright © 2021-2023 Twingineer LLC

## Reproduce the generated libraries

From the repository root, build the JAR with `./mvnw package`. The generators read the unpacked profile definitions on the class path. These commands work in a POSIX shell. On Windows, use semicolons between class-path entries. Omitting `--check` writes regenerated library files to the indicated profile directories.

```sh
profile_cp="architect-profile-kerml/src/main/resources:architect-profile-sysml2/src/main/resources:architect-cli/target/architect.jar"
java -cp "$profile_cp" dev.architect.profile.kerml.mapping.LibraryGenerator \
  third-party/sysml-model-libraries architect-profile-kerml/src/main/resources/dev/architect/profile/kerml/package --check
java -cp "$profile_cp" dev.architect.profile.sysml2.Sysml2Libraries \
  third-party/sysml-model-libraries architect-profile-sysml2/src/main/resources/dev/architect/profile/sysml2/package --check
```
