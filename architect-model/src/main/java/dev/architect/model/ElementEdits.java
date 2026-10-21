package dev.architect.model;

import java.util.UUID;

/** Value-level edits shared by tests and, later, commands. They do not check validity. */
public final class ElementEdits {
  private ElementEdits() {}

  public static Element renamed(Element e, String name) {
    return switch (e) {
      case UmlModel m -> new UmlModel(m.id(), name, m.documentation(), m.extensions());
      case UmlPackage p ->
          new UmlPackage(
              p.id(), p.ownerId(), name, p.visibility(), p.documentation(), p.extensions());
      case UmlClass c ->
          new UmlClass(
              c.id(),
              c.ownerId(),
              name,
              c.visibility(),
              c.isAbstract(),
              c.documentation(),
              c.extensions());
      case UmlInterface i ->
          new UmlInterface(
              i.id(), i.ownerId(), name, i.visibility(), i.documentation(), i.extensions());
      case UmlPrimitiveType t ->
          new UmlPrimitiveType(
              t.id(), t.ownerId(), name, t.visibility(), t.documentation(), t.extensions());
      case UmlComponent c ->
          new UmlComponent(
              c.id(),
              c.ownerId(),
              name,
              c.visibility(),
              c.isAbstract(),
              c.documentation(),
              c.extensions());
      case UmlAttribute a ->
          new UmlAttribute(
              a.id(),
              a.ownerId(),
              a.order(),
              name,
              a.visibility(),
              a.typeId(),
              a.multiplicity(),
              a.isStatic(),
              a.defaultValue(),
              a.documentation(),
              a.extensions());
      case UmlOperation o ->
          new UmlOperation(
              o.id(),
              o.ownerId(),
              o.order(),
              name,
              o.visibility(),
              o.returnTypeId(),
              o.isAbstract(),
              o.isStatic(),
              o.documentation(),
              o.extensions());
      case UmlParameter p ->
          new UmlParameter(
              p.id(),
              p.ownerId(),
              p.order(),
              name,
              p.direction(),
              p.typeId(),
              p.multiplicity(),
              p.documentation(),
              p.extensions());
      case UmlPort p ->
          new UmlPort(
              p.id(),
              p.ownerId(),
              name,
              p.visibility(),
              p.typeId(),
              p.multiplicity(),
              p.documentation(),
              p.extensions());
      case Dependency d ->
          new Dependency(
              d.id(),
              d.ownerId(),
              name,
              d.clientId(),
              d.supplierId(),
              d.documentation(),
              d.extensions());
      case Association a ->
          new Association(a.id(), a.ownerId(), name, a.ends(), a.documentation(), a.extensions());
      case Generalization g -> throw new IllegalArgumentException("Generalizations are unnamed");
      case InterfaceRealization r ->
          throw new IllegalArgumentException("Interface realizations are unnamed");
    };
  }

  public static Element documented(Element e, String doc) {
    return switch (e) {
      case UmlModel m -> new UmlModel(m.id(), m.name(), doc, m.extensions());
      case UmlPackage p ->
          new UmlPackage(p.id(), p.ownerId(), p.name(), p.visibility(), doc, p.extensions());
      case UmlClass c ->
          new UmlClass(
              c.id(), c.ownerId(), c.name(), c.visibility(), c.isAbstract(), doc, c.extensions());
      case UmlInterface i ->
          new UmlInterface(i.id(), i.ownerId(), i.name(), i.visibility(), doc, i.extensions());
      case UmlPrimitiveType t ->
          new UmlPrimitiveType(t.id(), t.ownerId(), t.name(), t.visibility(), doc, t.extensions());
      case UmlComponent c ->
          new UmlComponent(
              c.id(), c.ownerId(), c.name(), c.visibility(), c.isAbstract(), doc, c.extensions());
      case UmlAttribute a ->
          new UmlAttribute(
              a.id(),
              a.ownerId(),
              a.order(),
              a.name(),
              a.visibility(),
              a.typeId(),
              a.multiplicity(),
              a.isStatic(),
              a.defaultValue(),
              doc,
              a.extensions());
      case UmlOperation o ->
          new UmlOperation(
              o.id(),
              o.ownerId(),
              o.order(),
              o.name(),
              o.visibility(),
              o.returnTypeId(),
              o.isAbstract(),
              o.isStatic(),
              doc,
              o.extensions());
      case UmlParameter p ->
          new UmlParameter(
              p.id(),
              p.ownerId(),
              p.order(),
              p.name(),
              p.direction(),
              p.typeId(),
              p.multiplicity(),
              doc,
              p.extensions());
      case UmlPort p ->
          new UmlPort(
              p.id(),
              p.ownerId(),
              p.name(),
              p.visibility(),
              p.typeId(),
              p.multiplicity(),
              doc,
              p.extensions());
      case Generalization g ->
          new Generalization(g.id(), g.ownerId(), g.generalId(), doc, g.extensions());
      case InterfaceRealization r ->
          new InterfaceRealization(r.id(), r.ownerId(), r.contractId(), doc, r.extensions());
      case Dependency d ->
          new Dependency(
              d.id(), d.ownerId(), d.name(), d.clientId(), d.supplierId(), doc, d.extensions());
      case Association a ->
          new Association(a.id(), a.ownerId(), a.name(), a.ends(), doc, a.extensions());
    };
  }

  /** Changes the owner; ordered members keep their key, which is local to the new owner. */
  public static Element moved(Element e, UUID owner) {
    return switch (e) {
      case UmlModel m -> throw new IllegalArgumentException("The model root has no owner");
      case UmlPackage p ->
          new UmlPackage(
              p.id(), owner, p.name(), p.visibility(), p.documentation(), p.extensions());
      case UmlClass c ->
          new UmlClass(
              c.id(),
              owner,
              c.name(),
              c.visibility(),
              c.isAbstract(),
              c.documentation(),
              c.extensions());
      case UmlInterface i ->
          new UmlInterface(
              i.id(), owner, i.name(), i.visibility(), i.documentation(), i.extensions());
      case UmlPrimitiveType t ->
          new UmlPrimitiveType(
              t.id(), owner, t.name(), t.visibility(), t.documentation(), t.extensions());
      case UmlComponent c ->
          new UmlComponent(
              c.id(),
              owner,
              c.name(),
              c.visibility(),
              c.isAbstract(),
              c.documentation(),
              c.extensions());
      case UmlAttribute a ->
          new UmlAttribute(
              a.id(),
              owner,
              a.order(),
              a.name(),
              a.visibility(),
              a.typeId(),
              a.multiplicity(),
              a.isStatic(),
              a.defaultValue(),
              a.documentation(),
              a.extensions());
      case UmlOperation o ->
          new UmlOperation(
              o.id(),
              owner,
              o.order(),
              o.name(),
              o.visibility(),
              o.returnTypeId(),
              o.isAbstract(),
              o.isStatic(),
              o.documentation(),
              o.extensions());
      case UmlParameter p ->
          new UmlParameter(
              p.id(),
              owner,
              p.order(),
              p.name(),
              p.direction(),
              p.typeId(),
              p.multiplicity(),
              p.documentation(),
              p.extensions());
      case UmlPort p ->
          new UmlPort(
              p.id(),
              owner,
              p.name(),
              p.visibility(),
              p.typeId(),
              p.multiplicity(),
              p.documentation(),
              p.extensions());
      case Generalization g ->
          new Generalization(g.id(), owner, g.generalId(), g.documentation(), g.extensions());
      case InterfaceRealization r ->
          new InterfaceRealization(
              r.id(), owner, r.contractId(), r.documentation(), r.extensions());
      case Dependency d ->
          new Dependency(
              d.id(),
              owner,
              d.name(),
              d.clientId(),
              d.supplierId(),
              d.documentation(),
              d.extensions());
      case Association a ->
          new Association(a.id(), owner, a.name(), a.ends(), a.documentation(), a.extensions());
    };
  }
}
