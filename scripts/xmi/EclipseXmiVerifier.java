import java.nio.file.Path;
import java.util.*;
import org.eclipse.emf.common.util.Diagnostic;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.resource.impl.URIHandlerImpl;
import org.eclipse.emf.ecore.util.Diagnostician;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.util.ExtendedMetaData;
import org.eclipse.emf.ecore.xmi.XMLResource;
import org.eclipse.uml2.uml.*;
import org.eclipse.uml2.uml.Class;
import org.eclipse.uml2.uml.profile.standard.StandardPackage;
import org.eclipse.uml2.uml.resource.UMLResource;
import org.eclipse.uml2.uml.resource.XMI2UMLResource;
import org.eclipse.uml2.uml.resources.util.UMLResourcesUtil;

/** Independent consumer: deliberately has no Architect classes on its classpath. */
class EclipseXmiVerifier {
  public static void main(String[] args) throws Exception {
    var resources = UMLResourcesUtil.init(new ResourceSetImpl());
    resources
        .getURIConverter()
        .getURIHandlers()
        .add(
            0,
            new URIHandlerImpl() {
              @Override
              public boolean canHandle(URI uri) {
                return "http".equals(uri.scheme()) || "https".equals(uri.scheme());
              }

              @Override
              public java.io.InputStream createInputStream(URI uri, Map<?, ?> options)
                  throws java.io.IOException {
                throw new java.io.IOException(
                    "Unmapped external resource (consumer is offline): " + uri);
              }
            });
    // UML2's OMG reader uses the 20131001 namespace. Register the corrected 2.5.1
    // namespace against the same UML metamodel; do not rewrite the exported document.
    resources
        .getPackageRegistry()
        .put("http://www.omg.org/spec/UML/20161101", UMLPackage.eINSTANCE);
    resources
        .getPackageRegistry()
        .put("http://www.omg.org/spec/UML/20161101/StandardProfile", StandardPackage.eINSTANCE);
    var uriMap = resources.getURIConverter().getURIMap();
    uriMap.put(
        URI.createURI("http://www.omg.org/spec/UML/20161101/PrimitiveTypes.xmi"),
        URI.createURI(UMLResource.UML_PRIMITIVE_TYPES_LIBRARY_URI));
    uriMap.put(
        URI.createURI("http://www.omg.org/spec/UML/20161101/StandardProfile.xmi"),
        URI.createURI(UMLResource.STANDARD_PROFILE_URI));
    uriMap.put(
        URI.createURI("http://www.omg.org/spec/UML/20161101/UML.xmi"),
        URI.createURI(UMLResource.UML_METAMODEL_URI));
    resources
        .getResourceFactoryRegistry()
        .getExtensionToFactoryMap()
        .put("xmi", XMI2UMLResource.Factory.INSTANCE);
    // Load under its own base URI, so Eclipse's relative Ecore.metamodel.uml links resolve.
    resources.getResource(URI.createURI(UMLResource.UML_METAMODEL_URI), true);
    var resource =
        resources.getResource(
            URI.createFileURI(Path.of(args[0]).toAbsolutePath().toString()), true);
    if (args.length > 1 && args[1].equals("profile")) {
      EcoreUtil.resolveAll(resources);
      var profiles = new ArrayList<Profile>();
      resource
          .getAllContents()
          .forEachRemaining(
              e -> {
                if (e instanceof Profile p) profiles.add(p);
              });
      require(!profiles.isEmpty(), "profile declaration");
      for (var p : profiles) {
        var definition = p.define();
        resources.getPackageRegistry().put(p.getURI(), definition);
        org.eclipse.emf.ecore.EPackage.Registry.INSTANCE.put(p.getURI(), definition);
      }
      var uri = resource.getURI();
      resources.getResources().remove(resource);
      resource = resources.getResource(uri, true);
    }
    EcoreUtil.resolveAll(resources);
    require(resource.getErrors().isEmpty(), "load errors: " + resource.getErrors());
    require(resource.getWarnings().isEmpty(), "load warnings: " + resource.getWarnings());
    var unresolved = EcoreUtil.UnresolvedProxyCrossReferencer.find(resources);
    require(unresolved.isEmpty(), "unresolved references: " + unresolved.keySet());
    for (var unknown : ((XMLResource) resource).getEObjectToExtensionMap().values()) {
      require(unknown.getAnyAttribute().isEmpty(), "unrecognized attributes: " + unknown);
      for (var entry : unknown.getMixed()) {
        var feature = entry.getEStructuralFeature();
        require(
            "http://www.omg.org/spec/XMI/20131001"
                    .equals(ExtendedMetaData.INSTANCE.getNamespace(feature))
                && "Extension".equals(ExtendedMetaData.INSTANCE.getName(feature)),
            "unrecognized feature: " + entry);
      }
    }
    for (var root : resource.getContents()) {
      if (root instanceof org.eclipse.emf.ecore.xml.type.AnyType)
        require(
            "Documentation".equals(root.eClass().getName())
                && "http://www.omg.org/spec/XMI/20131001"
                    .equals(root.eClass().getEPackage().getNsURI()),
            "unrecognized top-level element: " + root);
    }
    var model =
        resource.getContents().stream()
            .filter(Model.class::isInstance)
            .map(Model.class::cast)
            .findFirst()
            .orElseThrow();
    var diagnostic = Diagnostician.INSTANCE.validate(model);
    print(diagnostic);
    require(diagnostic.getSeverity() < Diagnostic.WARNING, "UML validation failed");
    if (args.length > 1 && args[1].equals("semantic")) semantic(model);
    if (args.length > 1 && args[1].equals("library")) library(model);
    if (args.length > 1 && args[1].equals("profile")) profile(model);
    System.out.println(
        "PASS: loaded unchanged XMI, resolved references, validated UML"
            + (args.length > 1 ? ", checked " + args[1] + " semantics" : ""));
  }

  private static void profile(Model model) {
    var customer = named(model, "Customer", Class.class);
    var profile = named(model, "Audit", Profile.class);
    require(model.getAppliedProfiles().contains(profile), "custom profile application");
    var stereotype = profile.getOwnedStereotype("Tracked");
    require(
        stereotype != null
            && stereotype.getExtendedMetaclasses().getFirst().getName().equals("Class"),
        "custom stereotype extension");
    var applied = customer.getAppliedStereotypes();
    require(
        applied.size() == 1 && applied.getFirst().getName().equals("Tracked"),
        "custom stereotype application: " + applied);
    require(
        applied.getFirst().getProfile().getURI().equals(profile.getURI()),
        "custom stereotype namespace");
    require("sales".equals(customer.getValue(applied.getFirst(), "code")), "custom tag value");
  }

  private static void library(Model model) {
    var customer = named(model, "Customer", Component.class);
    var email = customer.getOwnedAttribute("email", null);
    require(email != null && email.getType() instanceof PrimitiveType, "external primitive type");
    require(
        email.getType().getName().equals("String")
            && email.getType().eResource() != model.eResource(),
        "library identity");
    require(customer.getAppliedStereotypes().size() == 1, "standard stereotype application");
    require(
        customer.getAppliedStereotypes().getFirst().getName().equals("Entity"),
        "Entity stereotype");
    require(
        model.getAllAppliedProfiles().stream().anyMatch(p -> p.getName().equals("StandardProfile")),
        "standard profile application");
    require(model.getPackagedElements().size() == 1, "libraries referenced, not duplicated");
  }

  private static void semantic(Model model) {
    require(model.getName().equals("Interoperability"), "model name");
    var customer = named(model, "Customer", Class.class);
    var order = named(model, "Order", Class.class);
    var entity = named(model, "Entity", Class.class);
    require(entity.isAbstract(), "abstract flag");
    require(customer.getGenerals().equals(List.of(entity)), "generalization");
    var name = customer.getOwnedAttribute("displayName", null);
    require(name != null && name.getType().getName().equals("String"), "property type");
    require(name.getLower() == 0 && name.getUpper() == 1, "property multiplicity");
    require(name.getVisibility() == VisibilityKind.PRIVATE_LITERAL, "visibility");
    require(
        customer.getOwnedComments().getFirst().getBody().equals("Customer & café <account>"),
        "documentation");
    var operation = customer.getOwnedOperations().getFirst();
    require(operation.getName().equals("submit"), "operation");
    var parameters = operation.getOwnedParameters();
    require(parameters.size() == 2, "parameter count");
    require(
        parameters.get(0).getName().equals("order") && parameters.get(0).getType() == order,
        "first parameter and reference identity");
    require(
        parameters.get(1).getName().equals("label")
            && parameters.get(1).getType() == name.getType(),
        "second parameter and reference identity");
    var association = named(model, "Orders", Association.class);
    require(association.getMemberEnds().size() == 2, "association member ends");
    require(association.getMemberEnds().get(0).getType() == customer, "first association end");
    require(association.getMemberEnds().get(1).getType() == order, "second association end");
    require(association.getMemberEnds().get(1).getUpper() == -1, "unlimited multiplicity");
    require(
        association.getMemberEnds().stream().allMatch(e -> e.getAssociation() == association),
        "opposites");
    require(customer.getNearestPackage() == order.getNearestPackage(), "package ownership");
    require(model.getPackagedElements().size() == 1, "root contents");
    require(customer.getNearestPackage().getPackagedElements().size() == 5, "package contents");
  }

  private static <T extends NamedElement> T named(
      Model model, String name, java.lang.Class<T> type) {
    var matches = new ArrayList<T>();
    for (var it = model.eAllContents(); it.hasNext(); ) {
      EObject value = it.next();
      if (type.isInstance(value) && name.equals(((NamedElement) value).getName()))
        matches.add(type.cast(value));
    }
    require(matches.size() == 1, "exactly one " + type.getSimpleName() + " named " + name);
    return matches.getFirst();
  }

  private static void print(Diagnostic d) {
    if (d.getSeverity() != Diagnostic.OK) System.out.println(d.getMessage());
    d.getChildren().forEach(EclipseXmiVerifier::print);
  }

  private static void require(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
