/* ******************************************************************************
 * Copyright (c) 2026 Max Oesterle
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Max Oesterle - initial API and implementation
 *******************************************************************************/

package tools.vitruv.multimodelocl.typechecker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.eclipse.emf.ecore.EcorePackage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.MultiModelOCLLexer;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.adapter.emf.MetamodelWrapper;
import tools.vitruv.multimodelocl.common.CompileError;
import tools.vitruv.multimodelocl.common.ErrorCollector;
import tools.vitruv.multimodelocl.common.OclLexers;
import tools.vitruv.multimodelocl.symboltable.ScopeAnnotator;
import tools.vitruv.multimodelocl.symboltable.SymbolTableBuilder;
import tools.vitruv.multimodelocl.symboltable.SymbolTableImpl;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Type checking of linguistic navigation (issue #31): {@code introspect()}, {@code element()} and
 * the whitelisted meta-level operations on {@code Mirror(T)}.
 *
 * <p>Uses the family metamodel: {@code Family} has {@code father : ?Member?} and {@code sons :
 * <Member>}; {@code Member} has {@code firstName : String}.
 */
class MirrorTypingTest {

  private static final Path FAMILY_ECORE =
      Path.of("src/test/resources/test-metamodels/family.ecore");

  private static MetamodelWrapper metamodels;
  private static Type member;
  private static Type eObject;
  private static Type eClass;
  private static Type eStructuralFeature;

  @BeforeAll
  static void loadMetamodels() throws IOException {
    metamodels = new MetamodelWrapper();
    metamodels.loadMetamodel(FAMILY_ECORE);
    member = Type.metaclassType(metamodels.resolveEClass("family", "Member"));
    eObject = Type.metaclassType(EcorePackage.Literals.EOBJECT);
    eClass = Type.metaclassType(EcorePackage.Literals.ECLASS);
    eStructuralFeature = Type.metaclassType(EcorePackage.Literals.ESTRUCTURAL_FEATURE);
  }

  // ==================== Harness ====================

  /** Result of type checking one constraint: the body type and the relevant diagnostics. */
  private record Checked(Type bodyType, List<CompileError> errors) {
    String messages() {
      return errors.stream().map(CompileError::getMessage).toList().toString();
    }

    Checked assertNoErrors() {
      assertTrue(errors.isEmpty(), "unexpected errors: " + messages());
      return this;
    }

    Checked assertSuggestion(String expected) {
      assertTrue(
          errors.stream().anyMatch(e -> expected.equals(e.getSuggestion())),
          "no error with suggestion '" + expected + "' in " + messages());
      return this;
    }

    Checked assertErrorContaining(String... fragments) {
      boolean found =
          errors.stream()
              .anyMatch(
                  e -> {
                    for (String fragment : fragments) {
                      if (!e.getMessage().contains(fragment)) {
                        return false;
                      }
                    }
                    return true;
                  });
      assertTrue(found, "no error containing " + List.of(fragments) + " in " + messages());
      return this;
    }
  }

  /**
   * Type checks {@code context <ctx> <kind>: <body>} (with an operation {@code op()} for {@code
   * pre}/{@code post}) and returns the body's type. Diagnostics that only complain about a
   * non-Boolean body are dropped, so arbitrary expressions can be typed.
   */
  private static Checked check(String context, String kind, String body) {
    // pre/post blocks belong to an operation context
    String header = "inv".equals(kind) ? context : context + "::op()";
    String source = "context " + header + " " + kind + ": " + body;
    MultiModelOCLLexer lexer = OclLexers.create(CharStreams.fromString(source));
    lexer.removeErrorListeners();
    CommonTokenStream tokens = new CommonTokenStream(lexer);
    MultiModelOCLParser parser = new MultiModelOCLParser(tokens);
    parser.removeErrorListeners();
    MultiModelOCLParser.ContextDeclCSContext tree = parser.contextDeclCS();

    ErrorCollector errors = new ErrorCollector();
    SymbolTableImpl symbolTable = new SymbolTableImpl(metamodels);
    ScopeAnnotator scopes = new ScopeAnnotator();
    new SymbolTableBuilder(symbolTable, metamodels, errors, scopes).visit(tree);
    TypeCheckVisitor typeChecker = new TypeCheckVisitor(symbolTable, metamodels, errors, scopes);
    typeChecker.setTokenStream(tokens);
    typeChecker.visit(tree);

    MultiModelOCLParser.SpecificationCSContext spec =
        specification(tree.classifierContextCS(0), kind);
    List<CompileError> relevant =
        errors.getErrors().stream()
            .filter(e -> !e.getMessage().contains("must be Boolean"))
            .toList();
    return new Checked(typeChecker.getNodeTypes().get(spec), relevant);
  }

  private static MultiModelOCLParser.SpecificationCSContext specification(
      MultiModelOCLParser.ClassifierContextCSContext classifier, String kind) {
    return switch (kind) {
      case "inv" -> classifier.invCS(0).specificationCS(0);
      case "post" -> classifier.postCS(0).specificationCS(0);
      default -> classifier.preCS(0).specificationCS(0);
    };
  }

  private static Checked member(String body) {
    return check("family::Member", "inv", body);
  }

  private static Checked family(String body) {
    return check("family::Family", "inv", body);
  }

  // ==================== Entering and leaving the meta-level ====================

  @Nested
  class EnterAndLeave {

    @Test
    void introspectYieldsMirrorOfReceiverType() {
      assertEquals(Type.mirror(member), member("self.introspect()").assertNoErrors().bodyType());
    }

    @Test
    void introspectThenElementHasStaticTypeOfSelf() {
      Type self = member("self").assertNoErrors().bodyType();
      assertEquals(self, member("self.introspect().element()").assertNoErrors().bodyType());
    }

    @Test
    void mirrorTypeNameIsReadable() {
      assertEquals("Mirror(family::Member)", member("self.introspect()").bodyType().getTypeName());
    }

    @Test
    void introspectOnOptionalYieldsOptionalMirror() {
      assertEquals(
          Type.optional(Type.mirror(member)),
          family("self.father.introspect()").assertNoErrors().bodyType());
    }

    @Test
    void introspectOnCollectionMapsElementWise() {
      Type sons = family("self.sons").bodyType();
      assertEquals(
          Type.preserveCollectionKind(sons, Type.mirror(member)),
          family("self.sons.introspect()").assertNoErrors().bodyType());
    }

    @Test
    void elementOnCollectionOfMirrorsMapsElementWise() {
      Type sons = family("self.sons").bodyType();
      assertEquals(sons, family("self.sons.introspect().element()").assertNoErrors().bodyType());
    }

    @Test
    void elementOnOptionalMirrorYieldsOptional() {
      assertEquals(
          Type.optional(member),
          family("self.father.introspect().element()").assertNoErrors().bodyType());
    }
  }

  // ==================== Whitelisted operations ====================

  @Nested
  class Whitelist {

    @Test
    void eClassYieldsEcoreEClass() {
      assertEquals(eClass, member("self.introspect().eClass()").assertNoErrors().bodyType());
    }

    @Test
    void eClassResultIsOrdinaryEcoreObjectWithNormalNavigation() {
      // ENamedElement.name is an EString with lower bound 0: EMF may return null
      assertEquals(
          Type.optional(Type.STRING),
          member("self.introspect().eClass().name").assertNoErrors().bodyType());
      Type supers = member("self.introspect().eClass().eAllSuperTypes").assertNoErrors().bodyType();
      assertTrue(supers.isCollection(), "eAllSuperTypes should be a collection: " + supers);
      assertEquals(eClass, supers.getElementType());
      member("self.introspect().eClass().ePackage.name").assertNoErrors();
    }

    @Test
    void eContainerYieldsOptionalMirrorOfEObject() {
      assertEquals(
          Type.optional(Type.mirror(eObject)),
          member("self.introspect().eContainer()").assertNoErrors().bodyType());
    }

    @Test
    void eContentsYieldsOrderedSetOfMirrors() {
      assertEquals(
          Type.orderedSet(Type.mirror(eObject)),
          member("self.introspect().eContents()").assertNoErrors().bodyType());
    }

    @Test
    void eAllContentsYieldsOrderedSetOfMirrors() {
      assertEquals(
          Type.orderedSet(Type.mirror(eObject)),
          member("self.introspect().eAllContents()").assertNoErrors().bodyType());
    }

    @Test
    void eContainingFeatureYieldsOptionalStructuralFeature() {
      assertEquals(
          Type.optional(eStructuralFeature),
          member("self.introspect().eContainingFeature()").assertNoErrors().bodyType());
    }

    @Test
    void eGetYieldsBagOfUnknown() {
      assertEquals(
          Type.bag(Type.UNKNOWN),
          member("self.introspect().eGet(self.introspect().eContainingFeature())")
              .assertNoErrors()
              .bodyType());
    }

    @Test
    void eGetRejectsNonFeatureArgument() {
      member("self.introspect().eGet(1)").assertErrorContaining("eGet", "EStructuralFeature");
    }

    @Test
    void eGetRejectsWrongArgumentCount() {
      member("self.introspect().eGet()").assertErrorContaining("eGet", "argument");
    }

    @Test
    void elementOfContentsMapsElementWise() {
      assertEquals(
          Type.orderedSet(eObject),
          member("self.introspect().eContents().element()").assertNoErrors().bodyType());
    }

    @Test
    void whitelistOperationOnOptionalMirrorIsOptional() {
      assertEquals(
          Type.optional(eClass),
          family("self.father.introspect().eClass()").assertNoErrors().bodyType());
      assertEquals(
          Type.optional(Type.mirror(eObject)),
          family("self.father.introspect().eContainer()").assertNoErrors().bodyType());
    }

    @Test
    void whitelistOperationOnCollectionOfMirrorsCollects() {
      Type classes = family("self.sons.introspect().eClass()").assertNoErrors().bodyType();
      assertTrue(classes.isCollection(), "expected a collection: " + classes);
      assertEquals(eClass, classes.getElementType());
      assertEquals(
          Type.orderedSet(Type.mirror(eObject)),
          family("self.sons.introspect().eContents()").assertNoErrors().bodyType());
    }

    @Test
    void issueExampleTypeChecks() {
      Checked checked =
          member(
                  "self.introspect().eContainer().element()"
                      + ".forAll(c | c.oclIsKindOf(family::Family))")
              .assertNoErrors();
      assertTrue(checked.bodyType().getElementType().isConformantTo(Type.BOOLEAN));
    }
  }

  // ==================== Errors ====================

  @Nested
  class Errors {

    @Test
    void nonWhitelistedOperationOnMirrorIsRejected() {
      member("self.introspect().eSet(self.introspect().eContainingFeature(), 1)")
          .assertErrorContaining("eSet", "Mirror(family::Member)");
    }

    @Test
    void nonWhitelistedOperationMessageListsAvailableOperations() {
      member("self.introspect().eUnset()").assertErrorContaining("eClass", "eContainer");
    }

    @Test
    void elementOnNonMirrorIsRejected() {
      member("self.element()").assertErrorContaining("element()", "Mirror");
    }

    @Test
    void introspectOnDataValueIsRejected() {
      member("self.firstName.introspect()").assertErrorContaining("introspect()");
    }

    @Test
    void propertyAccessOnMirrorPointsToElement() {
      member("self.introspect().firstName").assertErrorContaining("firstName", "element()");
    }

    @Test
    void metaOperationWithoutIntrospectPointsToIntrospect() {
      member("self.eClass()").assertErrorContaining("eClass", "introspect()");
    }

    @Test
    void errorReceiverDoesNotCascade() {
      Checked checked = member("self.unknownProp.introspect().eClass()");
      assertEquals(1, checked.errors().size(), checked.messages());
    }

    @Test
    void atPreAfterIntrospectKeepsMirrorType() {
      assertEquals(
          Type.mirror(member),
          check("family::Member", "post", "self.introspect()@pre").assertNoErrors().bodyType());
    }

    @Test
    void atPreAfterMirrorOperationKeepsItsType() {
      assertEquals(
          Type.orderedSet(Type.mirror(eObject)),
          check("family::Member", "post", "self.introspect().eContents()@pre")
              .assertNoErrors()
              .bodyType());
    }

    @Test
    void atPreAfterEGetStillRequiresCast() {
      check("family::Member", "post", G + "@pre.oclAsType(String)").assertNoErrors();
      check("family::Member", "post", G + "@pre.size()").assertNoErrors();
    }

    @Test
    void atPreAfterElementIsRejected() {
      check("family::Member", "post", "self.introspect().element()@pre")
          .assertErrorContaining("@pre");
    }

    @Test
    void atPreOutsidePostIsRejectedOnMirrors() {
      member("self.introspect()@pre").assertErrorContaining("@pre", "post");
    }

    @Test
    void atPreBeforeIntrospectIsAccepted() {
      check("family::Family", "post", "self.father@pre.introspect().eClass().name == \"x\"")
          .assertNoErrors();
    }
  }

  // ==================== Quick-fix suggestions ====================

  @Nested
  class Suggestions {

    @Test
    void metaOperationOnModelElementSuggestsIntrospect() {
      member("self.eClass()").assertSuggestion("introspect().eClass");
    }

    @Test
    void propertyOnMirrorSuggestsElement() {
      member("self.introspect().firstName").assertSuggestion("element().firstName");
    }

    @Test
    void misspelledMirrorOperationSuggestsClosestWhitelistName() {
      member("self.introspect().eContent()")
          .assertErrorContaining("eContent")
          .assertSuggestion("eContents");
    }

    @Test
    void misspelledIntrospectIsSuggested() {
      member("self.introspec()").assertErrorContaining("introspect").assertSuggestion("introspect");
    }
  }

  // ==================== eGet results require a cast ====================

  /** An eGet() call whose result type is only known at runtime. */
  private static final String G = "self.introspect().eGet(self.introspect().eContainingFeature())";

  @Nested
  class EGetRequiresCast {

    @Test
    void castToDataTypeIsAccepted() {
      assertEquals(
          Type.bag(Type.STRING), member(G + ".oclAsType(String)").assertNoErrors().bodyType());
    }

    @Test
    void castToMetaclassEnablesModelNavigation() {
      assertEquals(
          Type.bag(Type.STRING),
          member(G + ".oclAsType(family::Member).firstName").assertNoErrors().bodyType());
    }

    @Test
    void castToEObjectEnablesIntrospection() {
      member(G + ".oclAsType(ecore::EObject).introspect().eClass()").assertNoErrors();
    }

    @Test
    void castResultSupportsTypeDependentOperations() {
      member(G + ".oclAsType(Integer).sum()").assertNoErrors();
    }

    @Test
    void typeIndependentOperationsNeedNoCast() {
      member(G + ".size()").assertNoErrors();
      member(G + ".isEmpty()").assertNoErrors();
      member(G + ".oclIsKindOf(String)").assertNoErrors();
      member(G + ".select(x | x.oclIsKindOf(String)).oclAsType(String)").assertNoErrors();
    }

    @Test
    void propertyAccessWithoutCastIsRejected() {
      member(G + ".firstName").assertErrorContaining("firstName", "oclAsType");
    }

    @Test
    void typeDependentOperationWithoutCastIsRejected() {
      member(G + ".sum()").assertErrorContaining("sum()", "oclAsType");
      member(G + ".includes(1)").assertErrorContaining("includes()", "oclAsType");
    }

    @Test
    void mirrorOperationsWithoutCastAreRejected() {
      member(G + ".introspect()").assertErrorContaining("introspect()", "oclAsType");
      member(G + ".element()").assertErrorContaining("element()", "oclAsType");
    }

    @Test
    void singleUnknownValueStillRequiresCast() {
      member(G + ".any(x | true).firstName").assertErrorContaining("firstName", "oclAsType");
    }

    @Test
    void iteratorVariableStillRequiresCast() {
      member(G + ".select(x | x == 1)").assertErrorContaining("Unknown");
      member(G + ".exists(x | x.firstName == \"a\")")
          .assertErrorContaining("firstName", "oclAsType");
    }

    @Test
    void arithmeticWithoutCastIsRejected() {
      member(G + " + 1").assertErrorContaining("Unknown");
    }

    @Test
    void unknownConformsOnlyToItselfAndAny() {
      assertTrue(Type.UNKNOWN.isConformantTo(Type.ANY));
      assertTrue(Type.UNKNOWN.isConformantTo(Type.UNKNOWN));
      assertTrue(!Type.UNKNOWN.isConformantTo(Type.STRING));
      assertTrue(!Type.UNKNOWN.isConformantTo(eObject));
      assertTrue(!Type.STRING.isConformantTo(Type.UNKNOWN));
    }
  }

  // ==================== eGet typed by the static type of the feature ====================

  /** A feature statically typed {@code ?ecore::EReference?}. */
  private static final String REF = "self.introspect().eClass().eAllReferences.any(r | true)";

  /** A feature statically typed {@code ?ecore::EAttribute?}. */
  private static final String ATTR = "self.introspect().eClass().eAllAttributes.any(a | true)";

  @Nested
  class EGetRefinedByFeatureType {

    @Test
    void referenceYieldsMirrorsWithoutCast() {
      assertEquals(
          Type.bag(Type.mirror(eObject)),
          member("self.introspect().eGet(" + REF + ")").assertNoErrors().bodyType());
    }

    @Test
    void referenceResultAllowsMirrorOperationsWithoutCast() {
      member("self.introspect().eGet(" + REF + ").eClass().abstract").assertNoErrors();
      member("self.introspect().eGet(" + REF + ").eContainer()").assertNoErrors();
    }

    @Test
    void referenceResultCanLeaveTheMetaLevel() {
      assertEquals(
          Type.bag(eObject),
          member("self.introspect().eGet(" + REF + ").element()").assertNoErrors().bodyType());
    }

    @Test
    void referenceIteratorVariableIsRefined() {
      member(
              "self.introspect().eClass().eAllReferences"
                  + ".forAll(r | self.introspect().eGet(r).eClass().abstract)")
          .assertNoErrors();
    }

    @Test
    void castOfReferenceResultToDataTypeIsRejected() {
      member("self.introspect().eGet(" + REF + ").oclAsType(String)")
          .assertErrorContaining("Cannot cast");
    }

    @Test
    void attributeStillYieldsUnknown() {
      assertEquals(
          Type.bag(Type.UNKNOWN),
          member("self.introspect().eGet(" + ATTR + ")").assertNoErrors().bodyType());
      member("self.introspect().eGet(" + ATTR + ").eClass()")
          .assertErrorContaining("eClass()", "oclAsType");
    }

    @Test
    void generalFeatureStillYieldsUnknown() {
      assertEquals(Type.bag(Type.UNKNOWN), member(G).assertNoErrors().bodyType());
    }

    @Test
    void referenceRefinementIsLiftedOverCollectionReceiver() {
      // ordered receiver (eContents) ∨ unordered bag → ordered, non-unique: a sequence
      assertEquals(
          Type.sequence(Type.mirror(eObject)),
          member("self.introspect().eContents().eGet(" + REF + ")").assertNoErrors().bodyType());
    }
  }

  // ==================== ecore:: in the type environment ====================

  @Nested
  class EcoreMetamodel {

    @Test
    void ecoreTypesAreUsableAsQualifiedTypes() {
      member("self.introspect().eClass().oclIsKindOf(ecore::EClassifier)").assertNoErrors();
    }

    @Test
    void everyModelElementIsAnEObject() {
      member("self.oclIsKindOf(ecore::EObject)").assertNoErrors();
      assertTrue(member.isConformantTo(eObject));
    }

    @Test
    void ecoreTypeInLetDeclaration() {
      member("let c : ecore::EClass = self.introspect().eClass() in c.name == \"Member\"")
          .assertNoErrors();
    }
  }
}
