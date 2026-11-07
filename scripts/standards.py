#!/usr/bin/env python3
"""Fetch the pinned standard artifacts and generate the coverage inventories.

    scripts/standards.py fetch      [--cache DIR] [--standard UML] [--metamodels-only]
    scripts/standards.py inventory  [--cache DIR] [--check]

`fetch` downloads every artifact listed in docs/standards/artifacts.json into the cache
(default target/standards), verifying size and SHA-256; files already present with the right
checksum are not downloaded again; --standard limits it to one standard and --metamodels-only
skips the specification documents (what the XMI schema tests need). `inventory` regenerates docs/standards/inventory/*.csv from
the cached artifacts, docs/standards/uml-native.csv (written by the UML interchange module's
NativeInventoryTest) and the reviewed coverage map docs/standards/uml-coverage.csv. With
--check it writes nothing and exits 1 if a committed file differs.

The generated rows are the machine-readable seed of each inventory (docs/standards/README.md):
metaclasses, properties, query operations, constraints, enumerations, library packages and view
definitions, plus the diagram, notation and interchange families listed below. They are not the
whole inventory: notation and prose constraints still need the audit described in
docs/standards/README.md. Only the standard library is used, so the output does not depend on
what else is installed.
"""

import argparse
import csv
import hashlib
import io
import json
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
STANDARDS = ROOT / "docs" / "standards"
INVENTORY = STANDARDS / "inventory"
COLUMNS = [
    "id",
    "standard",
    "clause",
    "package",
    "construct",
    "name",
    "owner",
    "classification",
    "multiplicity",
    "type",
    "native",
    "status",
]

XMI_NS = ("http://www.omg.org/spec/XMI/20131001", "http://www.omg.org/spec/XMI/20161101",
          "http://schema.omg.org/spec/XMI/2.1")

# UML 2.5.1 clause of each top-level metamodel package.
UML_CLAUSES = {
    "CommonStructure": "7", "Values": "8", "Classification": "9", "SimpleClassifiers": "10",
    "StructuredClassifiers": "11", "Packages": "12", "CommonBehavior": "13",
    "StateMachines": "14", "Activities": "15", "Actions": "16", "Interactions": "17",
    "UseCases": "18", "Deployments": "19", "InformationFlows": "20",
}

# Native property name -> UML property name, where stripping the "Id" suffix is not enough.
# A value of None marks a native representation without a UML property of that name; those rows
# are reported as native-only so that each one gets an explicit mapping or extension decision.
UML_PROPERTY_ALIASES = {
    # native UML-profile property: UML property it stands for, or None for a native representation
    "documentation": "ownedComment",
    "multiplicity": "lowerValue",
    "returnType": "type",
    "partition": "inPartition",
    "instance": "represents",
    "association": "classifier",
    "receiver": None,
    "responsible": None,
    "enclosing": None,
    "stereotype": None,
    "metaclasses": None,
}

UML_DIAGRAMS = [
    # name, native diagram kind (empty if none)
    ("Class diagram", "ClassDiagram"),
    ("Object diagram", "ObjectDiagram"),
    ("Package diagram", "PackageDiagram"),
    ("Component diagram", "ComponentDiagram"),
    ("Composite structure diagram", "CompositeStructureDiagram"),
    ("Deployment diagram", "DeploymentDiagram"),
    ("Profile diagram", "ProfileDiagram"),
    ("Use case diagram", "UseCaseDiagram"),
    ("Activity diagram", "ActivityDiagram"),
    ("State machine diagram", "StateMachineDiagram"),
    ("Sequence diagram", "SequenceDiagram"),
    ("Communication diagram", "CommunicationDiagram"),
    ("Interaction overview diagram", "InteractionOverviewDiagram"),
    ("Timing diagram", "TimingDiagram"),
]

INTERCHANGE = {
    "UML": [("XMI 2.5.1 model interchange", "XmiImport/XmiExport", "partial"),
            ("UML diagram interchange (UMLDI)", "", "open")],
    "SysML": [("Textual notation (.sysml)", "", "open"),
              ("JSON interchange (SysML.json schema)", "", "open"),
              ("XMI interchange", "", "open"),
              ("Project interchange (.kpar)", "", "open")],
    "KerML": [("Textual notation (.kerml)", "", "open"),
              ("JSON interchange (KerML.json schema)", "", "open"),
              ("XMI interchange", "", "open"),
              ("Project interchange (.kpar)", "", "open")],
    "BPMN": [("BPMN 2.0 XML semantic interchange (Semantic.xsd)", "", "open"),
             ("BPMN diagram interchange (BPMNDI)", "", "open")],
}

BPMN_DIAGRAMS = ["Process diagram", "Collaboration diagram", "Conversation diagram",
                 "Choreography diagram"]


def load_manifest():
    return json.loads((STANDARDS / "artifacts.json").read_text(encoding="utf-8"))["artifacts"]


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def fetch(cache, standard=None, metamodels_only=False):
    failures = 0
    for artifact in load_manifest():
        if standard and artifact["standard"] != standard:
            continue
        if metamodels_only and artifact["role"] == "specification":
            continue
        target = cache / artifact["path"]
        if target.exists() and sha256(target.read_bytes()) == artifact["sha256"]:
            continue
        request = urllib.request.Request(artifact["url"], headers={"User-Agent": "architect"})
        with urllib.request.urlopen(request, timeout=300) as response:
            data = response.read()
        if len(data) != artifact["size"] or sha256(data) != artifact["sha256"]:
            print(f"MISMATCH {artifact['path']}: {len(data)} bytes, sha256 {sha256(data)}",
                  file=sys.stderr)
            failures += 1
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
        print(f"fetched {artifact['path']}")
    return 1 if failures else 0


def cached(cache, path):
    file = cache / path
    entry = next(a for a in load_manifest() if a["path"] == path)
    if not file.exists():
        sys.exit(f"{file} is missing; run scripts/standards.py fetch first")
    if sha256(file.read_bytes()) != entry["sha256"]:
        sys.exit(f"{file} does not match its pinned checksum; run fetch again")
    return file


def xmi_attr(element, name):
    for ns in XMI_NS:
        value = element.get(f"{{{ns}}}{name}")
        if value is not None:
            return value
    return None


def ref(element, name):
    """A reference written as an attribute, or as a child with xmi:idref or href."""
    value = element.get(name)
    if value is not None:
        return value.split()
    refs = []
    for child in element.findall(name):
        target = xmi_attr(child, "idref") or child.get("href")
        if target:
            refs.append(target.split("#")[-1])
    return refs


def literal(element, name, default):
    child = element.find(name)
    if child is None:
        return default
    return child.get("value", "0" if name == "lowerValue" else default)


class Metamodel:
    """Classes, properties, operations and constraints of a UML-encoded (XMI) metamodel."""

    def __init__(self, path, package_tag="packagedElement"):
        self.root = ET.parse(path).getroot()
        self.classes = {}
        self.enumerations = {}
        self.ids = {}
        self._walk(self.root, [], package_tag)

    def _walk(self, element, packages, tag):
        for child in element:
            kind = xmi_attr(child, "type")
            if kind in ("uml:Package", "uml:Model") or child.tag.endswith("}Package"):
                self._walk(child, packages + [child.get("name")], tag)
            elif kind == "uml:Class":
                self.classes[xmi_attr(child, "id")] = (packages, child)
            elif kind == "uml:Enumeration":
                self.enumerations[xmi_attr(child, "id")] = (packages, child)
            if xmi_attr(child, "id"):
                self.ids[xmi_attr(child, "id")] = child

    def name_of(self, target):
        element = self.ids.get(target)
        return element.get("name") if element is not None else target.split("-")[-1]

    def supers(self, class_id):
        _, element = self.classes[class_id]
        return [g for gen in element.findall("generalization") for g in ref(gen, "general")]


def multiplicity(element):
    lower = literal(element, "lowerValue", "1")
    upper = literal(element, "upperValue", "1")
    return lower if lower == upper else f"{lower}..{upper}"


def classification(element, abstract_default="concrete"):
    flags = []
    if element.get("isAbstract") == "true":
        flags.append("abstract")
    if element.get("isDerived") == "true":
        flags.append("derived")
    if element.get("isDerivedUnion") == "true":
        flags.append("union")
    if element.get("isReadOnly") == "true":
        flags.append("read-only")
    return " ".join(flags) or abstract_default


def xmi_rows(standard, prefix, model, clause_of):
    rows = []
    for class_id, (packages, element) in model.classes.items():
        name = element.get("name")
        package = "::".join(packages[1:]) or packages[0]
        clause = clause_of(packages)
        supers = " ".join(sorted(model.name_of(s) for s in model.supers(class_id)))
        rows.append(row(f"{prefix}:{name}", standard, clause, package, "metaclass", name, "",
                        classification(element), "", supers))
        for prop in element.findall("ownedAttribute"):
            types = ref(prop, "type")
            rows.append(row(f"{prefix}:{name}::{prop.get('name')}", standard, clause, package,
                            "property", prop.get("name"), name,
                            classification(prop, "stored"), multiplicity(prop),
                            model.name_of(types[0]) if types else ""))
        for op in element.findall("ownedOperation"):
            rows.append(row(f"{prefix}:{name}::{op.get('name')}()", standard, clause, package,
                            "query", op.get("name"), name, "operation", "", ""))
        for rule in element.findall("ownedRule"):
            rows.append(row(f"{prefix}:{name}::[{rule.get('name')}]", standard, clause, package,
                            "constraint", rule.get("name"), name, "constraint", "", ""))
    for enum_id, (packages, element) in model.enumerations.items():
        name = element.get("name")
        package = "::".join(packages[1:]) or packages[0]
        clause = clause_of(packages)
        rows.append(row(f"{prefix}:{name}", standard, clause, package, "enumeration", name, "",
                        "enumeration", "", ""))
        for lit in element.findall("ownedLiteral"):
            rows.append(row(f"{prefix}:{name}::{lit.get('name')}", standard, clause, package,
                            "literal", lit.get("name"), name, "literal", "", ""))
    return rows


def row(id, standard, clause, package, construct, name, owner, classification, mult, type,
        native="", status="open"):
    return dict(id=id, standard=standard, clause=clause, package=package, construct=construct,
                name=name, owner=owner, classification=classification, multiplicity=mult,
                type=type, native=native, status=status)


def uml_inventory(cache):
    model = Metamodel(cached(cache, "UML-2.5.1/UML.xmi"))
    clause = lambda packages: UML_CLAUSES.get(packages[1] if len(packages) > 1 else "", "")
    rows = xmi_rows("UML 2.5.1", "uml", model, clause)
    by_name = {element.get("name"): cid for cid, (_, element) in model.classes.items()}

    # Where each UML property is declared, searching a metaclass and its supertypes.
    def declaring(metaclass, prop):
        seen, queue = set(), [by_name.get(metaclass)]
        while queue:
            cid = queue.pop(0)
            if cid is None or cid in seen:
                continue
            seen.add(cid)
            _, element = model.classes[cid]
            if any(p.get("name") == prop for p in element.findall("ownedAttribute")):
                return element.get("name")
            queue.extend(model.supers(cid))
        return None

    native_kinds, native_props, native_only, diagrams = {}, {}, [], set()
    with open(STANDARDS / "uml-native.csv", encoding="utf-8", newline="") as f:
        for record in csv.DictReader(f):
            if record["construct"] in ("element", "relationship"):
                native_kinds.setdefault(record["metaclass"], []).append(record["native"])
            elif record["construct"] == "diagram":
                diagrams.add(record["native"])
            else:
                prop = record["property"]
                base = prop.split(".")[-1] if prop.startswith("ends[") else prop
                uml = UML_PROPERTY_ALIASES.get(base, base)
                if prop.startswith("ends["):
                    owner = declaring("Property", uml) if uml else None
                else:
                    owner = declaring(record["metaclass"], uml) if uml else None
                native = f"{record['native']}.{prop}"
                if owner:
                    native_props.setdefault((owner, uml), []).append(native)
                    if base == "multiplicity":
                        native_props.setdefault(("MultiplicityElement", "upperValue"), []).append(
                            native)
                else:
                    native_only.append((record["native"], prop, record["metaclass"]))

    for r in rows:
        if r["construct"] == "metaclass" and r["name"] in native_kinds:
            r["native"] = " ".join(native_kinds[r["name"]])
            r["status"] = "partial"
        elif r["construct"] == "property" and (r["owner"], r["name"]) in native_props:
            r["native"] = " ".join(sorted(set(native_props[(r["owner"], r["name"])])))
            r["status"] = "partial"
    for kind, prop, metaclass in sorted(native_only):
        rows.append(row(f"native:{kind}.{prop}", "UML 2.5.1", "", "", "native-only", prop,
                        metaclass, "native representation", "", "", f"{kind}.{prop}",
                        "decision"))

    profile = ET.parse(cached(cache, "UML-2.5.1/StandardProfile.xmi")).getroot()
    for st in profile.iter("packagedElement"):
        if xmi_attr(st, "type") == "uml:Stereotype":
            rows.append(row(f"uml-std:{st.get('name')}", "UML 2.5.1", "22", "StandardProfile",
                            "stereotype", st.get("name"), "", "library", "", ""))
    for prim in ET.parse(cached(cache, "UML-2.5.1/PrimitiveTypes.xmi")).getroot().iter(
            "packagedElement"):
        if xmi_attr(prim, "type") == "uml:PrimitiveType":
            name = prim.get("name")
            native = "PrimitiveType" if name in ("Boolean", "Integer", "Real", "String",
                                                 "UnlimitedNatural") else ""
            rows.append(row(f"uml-prim:{name}", "UML 2.5.1", "21", "PrimitiveTypes",
                            "primitive", name, "", "library", "", "", native,
                            "partial" if native else "open"))

    di = Metamodel(cached(cache, "UML-2.5.1/UMLDI.xmi"))
    for r in xmi_rows("UML 2.5.1", "umldi", di, lambda p: "Annex B"):
        r["construct"] = "di-" + r["construct"]
        rows.append(r)
    for name, native in UML_DIAGRAMS:
        rows.append(row(f"uml-diagram:{name}", "UML 2.5.1", "Annex A", "", "diagram", name, "",
                        "notation", "", "", native,
                        "partial" if native and native in diagrams else "open"))
    for name, native, status in INTERCHANGE["UML"]:
        rows.append(row(f"uml-interchange:{name}", "UML 2.5.1", "", "", "interchange", name,
                        "", "interchange", "", "", native, status))

    # The reviewed coverage map (milestone 4c) decides the status of the rows it lists;
    # UmlCoverageTest checks that it lists every metamodel row and that its evidence exists.
    coverage = STANDARDS / "uml-coverage.csv"
    if coverage.exists():
        with open(coverage, encoding="utf-8", newline="") as f:
            outcomes = {record["id"]: record["outcome"] for record in csv.DictReader(f)}
        for r in rows:
            if r["id"] in outcomes:
                r["status"] = outcomes[r["id"]]
    return rows


def kpar_rows(standard, prefix, cache, paths):
    rows = []
    for path in paths:
        with zipfile.ZipFile(cached(cache, path)) as archive:
            names = [n for n in archive.namelist() if "__MACOSX" not in n]
            project = json.loads(archive.read(next(n for n in names if n.endswith(".project.json"))))
            meta = json.loads(archive.read(next(n for n in names if n.endswith(".meta.json"))))
            sources = {n.split("/")[-1]: n for n in names if n.endswith((".sysml", ".kerml"))}
            library = project["name"]
            rows.append(row(f"{prefix}-lib:{library}", standard, "9", library, "library",
                            library, "", f"version {project['version']}", "", ""))
            for package, file in sorted(meta["index"].items()):
                status = "open" if file in sources else "artifact-defect"
                rows.append(row(f"{prefix}-lib:{library}::{package}", standard, "9", library,
                                "library-package", package, library, "library", "", file, "",
                                status))
                if package == "StandardViewDefinitions" and file in sources:
                    text = archive.read(sources[file]).decode("utf-8")
                    for view in sorted(set(re.findall(r"\bview\s+def\s+(?:<\w+>\s*)?(\w+)", text))):
                        rows.append(row(f"{prefix}-view:{view}", standard, "9", package,
                                        "view-definition", view, package, "notation", "", ""))
    return rows


def sysml_inventory(cache):
    model = Metamodel(cached(cache, "SysML-2.0/SysML.xmi"))
    rows = xmi_rows("SysML 2.0", "sysml", model, lambda p: "8.3")
    rows += kpar_rows("SysML 2.0", "sysml", cache, [
        "SysML-2.0/Systems-Library.kpar", "SysML-2.0/Analysis-Domain-Library.kpar",
        "SysML-2.0/Cause-and-Effect-Domain-Library.kpar", "SysML-2.0/Geometry-Domain-Library.kpar",
        "SysML-2.0/Metadata-Domain-Library.kpar",
        "SysML-2.0/Quantities-and-Units-Domain-Library.kpar",
        "SysML-2.0/Requirement-Derivation-Domain-Library.kpar"])
    for name, native, status in INTERCHANGE["SysML"]:
        rows.append(row(f"sysml-interchange:{name}", "SysML 2.0", "", "", "interchange", name,
                        "", "interchange", "", "", native, status))
    return rows


def kerml_inventory(cache):
    model = Metamodel(cached(cache, "KerML-1.0/KerML.xmi"))
    rows = xmi_rows("KerML 1.0", "kerml", model, lambda p: "8.3")
    rows += kpar_rows("KerML 1.0", "kerml", cache, [
        "KerML-1.0/Semantic-Library.kpar", "KerML-1.0/Data-Type-Library.kpar",
        "KerML-1.0/Function-Library.kpar"])
    for name, native, status in INTERCHANGE["KerML"]:
        rows.append(row(f"kerml-interchange:{name}", "KerML 1.0", "", "", "interchange", name,
                        "", "interchange", "", "", native, status))
    return rows


def cmof_rows(standard, prefix, path, package):
    root = ET.parse(path).getroot()
    rows = []
    ids = {xmi_attr(e, "id"): e for e in root.iter() if xmi_attr(e, "id")}

    def name_of(target):
        element = ids.get(target)
        return element.get("name") if element is not None else target.split("#")[-1]

    for member in root.iter("ownedMember"):
        kind = xmi_attr(member, "type")
        name = member.get("name")
        if kind == "cmof:Class":
            supers = " ".join(sorted(name_of(s) for s in member.get("superClass", "").split()))
            rows.append(row(f"{prefix}:{name}", standard, "", package, "metaclass", name, "",
                            classification(member), "", supers))
            for prop in member.findall("ownedAttribute"):
                lower, upper = prop.get("lower", "1"), prop.get("upper", "1")
                mult = lower if lower == upper else f"{lower}..{upper}"
                types = ref(prop, "type")
                rows.append(row(f"{prefix}:{name}::{prop.get('name')}", standard, "", package,
                                "property", prop.get("name"), name,
                                classification(prop, "stored"), mult,
                                name_of(types[0]) if types else ""))
        elif kind == "cmof:Enumeration":
            rows.append(row(f"{prefix}:{name}", standard, "", package, "enumeration", name, "",
                            "enumeration", "", ""))
            for lit in member.findall("ownedLiteral"):
                rows.append(row(f"{prefix}:{name}::{lit.get('name')}", standard, "", package,
                                "literal", lit.get("name"), name, "literal", "", ""))
    return rows


def bpmn_inventory(cache):
    rows = cmof_rows("BPMN 2.0.2", "bpmn", cached(cache, "BPMN-2.0.2/BPMN20.cmof"), "BPMN20")
    rows += cmof_rows("BPMN 2.0.2", "bpmn-infra",
                      cached(cache, "BPMN-2.0.2/Infrastructure.cmof"), "Infrastructure")
    for path, package in (("BPMN-2.0.2/BPMNDI.cmof", "BPMNDI"), ("BPMN-2.0.2/DI.cmof", "DI"),
                          ("BPMN-2.0.2/DC.cmof", "DC")):
        for r in cmof_rows("BPMN 2.0.2", package.lower(), cached(cache, path), package):
            r["clause"] = "12"
            r["construct"] = "di-" + r["construct"]
            rows.append(r)
    for name in BPMN_DIAGRAMS:
        rows.append(row(f"bpmn-diagram:{name}", "BPMN 2.0.2", "", "", "diagram", name, "",
                        "notation", "", ""))
    for name, native, status in INTERCHANGE["BPMN"]:
        rows.append(row(f"bpmn-interchange:{name}", "BPMN 2.0.2", "", "", "interchange", name,
                        "", "interchange", "", "", native, status))
    return rows


def render(rows):
    out = io.StringIO()
    writer = csv.DictWriter(out, COLUMNS, lineterminator="\n")
    writer.writeheader()
    seen = set()
    for r in sorted(rows, key=lambda r: r["id"]):
        if r["id"] in seen:
            sys.exit(f"duplicate inventory id {r['id']}")
        seen.add(r["id"])
        if r["construct"].endswith("metaclass") and "abstract" in r["classification"] \
                and r["status"] == "open":
            r["status"] = "abstract"
        writer.writerow(r)
    return out.getvalue()


def summary(outputs):
    lines = ["# Inventory summary", "",
             "Generated by `scripts/standards.py inventory`; do not edit. Status counts are "
             "evidence in the current baseline, not completion of the profile milestones.", ""]
    for file, text in outputs.items():
        records = list(csv.DictReader(io.StringIO(text)))
        lines.append(f"## {file}")
        lines.append("")
        constructs = sorted({r["construct"] for r in records})
        statuses = sorted({r["status"] for r in records})
        lines.append("| Construct | " + " | ".join(statuses) + " | Total |")
        lines.append("| --- | " + " | ".join("---:" for _ in statuses) + " | ---: |")
        for construct in constructs:
            subset = [r for r in records if r["construct"] == construct]
            counts = [sum(1 for r in subset if r["status"] == s) for s in statuses]
            lines.append(f"| {construct} | " + " | ".join(str(c) for c in counts)
                         + f" | {len(subset)} |")
        lines.append("")
    return "\n".join(lines)


def inventory(cache, check):
    outputs = {
        "uml-2.5.1.csv": render(uml_inventory(cache)),
        "sysml-2.0.csv": render(sysml_inventory(cache)),
        "kerml-1.0.csv": render(kerml_inventory(cache)),
        "bpmn-2.0.2.csv": render(bpmn_inventory(cache)),
    }
    outputs_md = {"summary.md": summary(outputs)}
    stale = []
    for file, text in {**outputs, **outputs_md}.items():
        target = INVENTORY / file
        current = target.read_text(encoding="utf-8") if target.exists() else None
        if current != text:
            stale.append(file)
            if not check:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(text, encoding="utf-8")
    if check and stale:
        print("stale inventory files: " + ", ".join(stale), file=sys.stderr)
        return 1
    for file in stale:
        print(f"wrote docs/standards/inventory/{file}")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("command", choices=["fetch", "inventory"])
    parser.add_argument("--cache", type=Path, default=ROOT / "target" / "standards")
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--standard", help="fetch only this standard's artifacts, e.g. UML")
    parser.add_argument("--metamodels-only", action="store_true",
                        help="skip the specification documents")
    args = parser.parse_args()
    if args.command == "fetch":
        return fetch(args.cache, args.standard, args.metamodels_only)
    return inventory(args.cache, args.check)


if __name__ == "__main__":
    sys.exit(main())
