# SysML backend study kit

Evidence for [ADR 0016](../../docs/adr/0016-sysml-semantic-backend.md). Not part of the build or
the release; nothing here is shipped.

## Candidate under test

SysML v2 Pilot Implementation, release `2026-04`: the last monthly release whose bundled
libraries are the formal KerML 1.0.0 / SysML 2.0.0 versions (later releases carry
`1.1.0-dev` / `2.1.0-dev` libraries tracking the next revision).

| Artifact | SHA-256 |
| --- | --- |
| `jupyter-sysml-kernel-0.59.0.zip` (123,399,583 bytes) | `1ef7e89abebbc008c5c2707f8b2f34630b3ab971de7b38f6d0240da6f461a828` |
| `sysml/jupyter-sysml-kernel-0.59.0-all.jar` inside it (130,217,151 bytes) | `7d6f1f2d555ddde2538a2b4f726709ba261567aa6c7eb172ad7db762d01efbaf` |

Download from
`https://github.com/Systems-Modeling/SysML-v2-Pilot-Implementation/releases/download/2026-04/jupyter-sysml-kernel-0.59.0.zip`
into a new empty directory outside the repository, check the checksum, and unzip it there.

## Fixtures

| File | What it exercises |
| --- | --- |
| `target/standards/SysML-2.0/ptc-25-04-31.sysml` | OMG's informative vehicle example (fetched by `scripts/standards.py fetch`): large, imports ISQ/SI libraries |
| `fixtures/redefinition.sysml` | Specialization, redefinition (`redefines`, `:>>`), subsetting, multiplicity on parts, implicit library supertypes |
| `fixtures/connections.sysml` | A three-end connection definition and usage, binary `connect`, `flow`, `allocation` |
| `fixtures/behavior.sysml` | Actions with succession, a state machine with accept triggers, a requirement with a constraint over quantities and units, a view definition with a filter |
| `fixtures/invalid.sysml` | A specialization cycle, an unresolved type, a type mismatch: must be diagnosed, not crash |

## Running

The run's results are recorded in ADR 0016. `python3 -I scripts/pilot.py fetch` downloads and
verifies the release into `target/pilot`; the oracle suite (`Oracle.java`, run by
`PilotOracleTest`) compares the Pilot with Architect on these fixtures. To rerun the study, from
the repository root with `$PILOT` that folder (the library as an absolute path ending in `/`):

```sh
javac -cp "$PILOT/jupyter-sysml-kernel-0.59.0-all.jar" -d target/sysml-study scripts/sysml-study/Harness.java
for run in 1 2; do
  /usr/bin/time -l java -Djava.awt.headless=true -Xlog:class+load=info:file=target/sysml-study/classes-$run.log \
    -cp "target/sysml-study:$PILOT/jupyter-sysml-kernel-0.59.0-all.jar" Harness "$PWD/$PILOT/sysml.library/" \
    target/standards/SysML-2.0/ptc-25-04-31.sysml scripts/sysml-study/fixtures/*.sysml \
    > target/sysml-study/run-$run.txt 2> target/sysml-study/time-$run.txt
done
diff target/sysml-study/run-1.txt target/sysml-study/run-2.txt   # timings differ; ID digests must not
grep -c ' java.awt' target/sysml-study/classes-1.log               # AWT classes loaded headlessly?
```

Record in ADR 0016: library load time, per-fixture time and issues, peak RSS, whether model and
library ID digests match across the two runs, and whether AWT/Swing or native libraries were
loaded.
