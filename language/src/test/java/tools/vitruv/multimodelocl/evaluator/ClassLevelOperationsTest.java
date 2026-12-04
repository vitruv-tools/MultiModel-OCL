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

package tools.vitruv.multimodelocl.evaluator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * Class-level operations that complement linguistic navigation (#34): type names as values, {@code
 * oclIsIndirectKindOf}, {@code allDirectInstances}/{@code allIndirectInstances}, {@code
 * allInstances} of Ecore classes over the registered metamodels, {@code oclInstances}, {@code
 * oclSubtypes}/{@code oclAllSubtypes}, and {@code context {A, B}}.
 *
 * <p>Model ({@link EdgeFixture}): {@code r1 { items: a1 (SubA), b1 (SubB), a2 (SubA); others: o1,
 * o2 }} and {@code r2 { items: b2 (SubB) }}; {@code Item} is abstract with the subclasses {@code
 * SubA} and {@code SubB}. The metamodel {@code uni} (registered globally, names used nowhere else)
 * has two classes with equally named features of different types, for {@code context {A, B}}.
 */
class ClassLevelOperationsTest {

  private static final EPackage UNI = createUniPackage();

  static {
    EPackage.Registry.INSTANCE.put(UNI.getNsURI(), UNI);
  }

  private EdgeFixture fx;

  @org.junit.jupiter.api.AfterAll
  static void unregisterUni() {
    EPackage.Registry.INSTANCE.remove(UNI.getNsURI());
  }

  @BeforeEach
  void createModel() {
    fx = EdgeFixture.create();
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // a type name in value position is its EClass
        "context edge::Root inv: edge::SubA.name == 'SubA' => 0",
        "context edge::Root inv: edge::SubA.oclIsKindOf(ecore::EClass) => 0",
        "context edge::Root inv: edge::SubA.eSuperTypes.includes(edge::Item) => 0",
        "context edge::Root inv: edge::SubA == edge::SubA and edge::SubA != edge::SubB => 0",
        "context edge::Root inv: self.introspect().eClass() == edge::Root => 0",
        "context edge::Item inv: self.introspect().eClass() == edge::SubA => 2",
        // oclIsIndirectKindOf: an instance of a proper subtype
        "context edge::Item inv: self.oclIsIndirectKindOf(edge::Item) => 0",
        "context edge::Item inv: self.oclIsIndirectKindOf(edge::SubA) => 4",
        "context edge::Root inv: self.oclIsIndirectKindOf(ecore::EObject) => 0",
        "context edge::Root inv: not self.oclIsIndirectKindOf(edge::Root) => 0",
        // allDirectInstances / allIndirectInstances
        "context edge::Root inv: edge::Item.allDirectInstances().isEmpty() => 0",
        "context edge::Root inv: edge::Item.allIndirectInstances().size() == 4 => 0",
        "context edge::Root inv: edge::SubA.allDirectInstances().size() == 2 => 0",
        "context edge::Root inv: edge::SubA.allIndirectInstances().isEmpty() => 0",
        "context edge::Root inv: edge::Item.allInstances().size()"
            + " == edge::Item.allDirectInstances().size()"
            + " + edge::Item.allIndirectInstances().size() => 0",
        // allInstances of Ecore classes: the elements of all registered metamodels
        "context edge::Root inv: ecore::EClass.allInstances().includes(edge::SubA) => 0",
        "context edge::Root inv: ecore::EClass.allInstances().includes(ecore::EClass) => 0",
        "context edge::Root inv: ecore::EClass.allInstances()"
            + ".select(c | c.ePackage.name == 'edge').size() == 5 => 0",
        "context edge::Root inv: ecore::EPackage.allInstances().exists(p | p.name == 'edge') => 0",
        "context edge::Root inv: ecore::EReference.allInstances()"
            + ".select(r | r.eContainingClass == edge::Root).name.includes('items') => 0",
        "context edge::Root inv: ecore::EStructuralFeature.allDirectInstances().isEmpty() => 0",
        "context edge::Root inv: ecore::EStructuralFeature.allIndirectInstances()"
            + ".includes(edge::Root.eStructuralFeatures.first()) => 0",
        // oclInstances: all instances of a computed class
        "context edge::Root inv: edge::SubA.oclInstances().size() == 2 => 0",
        "context edge::Root inv: edge::Item.oclInstances().size() == 4 => 0",
        "context edge::Root inv: self.introspect().eClass().oclInstances().size() == 2 => 0",
        "context edge::Root inv: ecore::EClass.allInstances()"
            + ".select(c | c.name == 'Other' and c.ePackage.name == 'edge')"
            + ".oclInstances().size() == 2 => 0",
        "context edge::Root inv: edge::Item.oclSubtypes().select(c | c.name == 'Nope')"
            + ".oclInstances().isEmpty() => 0",
        "context edge::Root inv: edge::Item.allDirectInstances().isEmpty()"
            + " and edge::Item.oclInstances().notEmpty() => 0",
        // oclSubtypes / oclAllSubtypes: direct / transitive, across the registered metamodels
        "context edge::Root inv: edge::Item.oclSubtypes().size() == 2 => 0",
        "context edge::Root inv: edge::Item.oclSubtypes().includes(edge::SubB) => 0",
        "context edge::Root inv: edge::SubA.oclSubtypes().isEmpty() => 0",
        "context edge::Root inv: edge::SubA.oclAllSubtypes().isEmpty() => 0",
        "context edge::Root inv: not edge::Item.oclAllSubtypes().includes(edge::Item) => 0",
        "context edge::Root inv: ecore::ETypedElement.oclAllSubtypes().includes(ecore::EReference)"
            + " => 0",
        "context edge::Root inv: not ecore::ETypedElement.oclSubtypes()"
            + ".includes(ecore::EReference) => 0",
        // context {A, B}: one invariant for unrelated classes sharing a feature
        "context {edge::SubA, edge::SubB} inv: self.value > 0 => 0",
        "context {edge::SubA, edge::SubB} inv: self.value > 4 => 1",
        "context {edge::SubB, edge::Other} inv: self.label.size() >= 0 => 0",
        "context {edge::SubB, edge::Other} inv: self.label.notEmpty() => 1",
        "context {edge::SubB, edge::Other} inv: self.oclIsKindOf(edge::Other) => 2",
        // classes without instances: nothing to check
        "context {uni::U1, uni::U2} inv: false => 0",
        // self of a context list conforms to what every member conforms to
        "context {edge::SubA, edge::SubB} inv: edge::Item.allInstances().includes(self) => 0",
        "context {edge::SubA, edge::SubB} inv: let s = self in s.value > 0 => 0",
        // members related by inheritance: every instance once
        "context {edge::Item, edge::SubA} inv: false => 4",
        // a context of an Ecore class ranges over the registered metamodels, like allInstances()
        "context ecore::EPackage inv: not (self.name == 'edge') => 1",
        // computed classes in an iterator
        "context edge::Root inv: edge::Item.oclSubtypes().forAll(c | c.oclInstances().size() == 2)"
            + " => 0"
      })
  void operationsEvaluate(String constraint, int expectedViolations) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);

    compiler.compile(constraint.replace('\'', '"'));

    assertFalse(compiler.hasErrors(), () -> constraint + " errors: " + messages(compiler));
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        "context edge::Root inv: self.oclSubtypes().isEmpty() => requires an ecore::EClass",
        "context edge::Root inv: 5.oclInstances().isEmpty() => requires an ecore::EClass",
        "context edge::Root inv: edge::SubA.oclSubtypes(1).isEmpty() => expects 0 arguments",
        // context {A, B}: features must exist in every class with the same type
        "context {uni::U1, uni::U2} inv: self.amount > 0 => 'amount' has different types",
        "context {uni::U1, uni::U2} inv: self.ref.notEmpty() => 'ref' has different types",
        "context {uni::U1, edge::Other} inv: self.tag.notEmpty() => not a feature of every",
        "context {edge::SubA, edge::SubA} inv: true => listed twice",
        "context {edge::SubA, edge::Nope} inv: true => Nope",
        "context {edge::SubA, edge::SubB}::check() inv: true => operation context",
        // allInstances() of a class computed as a value: use oclInstances()
        "context edge::Root inv: let t = edge::SubA in t.allInstances().isEmpty()"
            + " => needs a type name",
        "context edge::Root inv: self.introspect().eClass().allDirectInstances().isEmpty()"
            + " => needs a type name",
        "context {edge::SubA, edge::SubB} inv: self.allInstances().isEmpty()"
            + " => not defined on a context list"
      })
  void misuseIsRejected(String constraint, String expectedMessage) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);

    compiler.compile(constraint.replace('\'', '"'));

    List<String> messages = messages(compiler);
    assertTrue(compiler.hasErrors(), () -> constraint + " should not compile");
    String expected = expectedMessage == null ? "" : expectedMessage.replace('\'', '"');
    assertTrue(
        messages.stream().anyMatch(m -> m.replace('\'', '"').contains(expected)),
        () -> constraint + " errors: " + messages);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // shared features of equal type are available, also references to the same class
        "context {uni::U1, uni::U2} inv: self.tag.size() >= 0",
        "context {uni::U1, uni::U2} inv: self.other.size() >= 0"
      })
  void compatibleSharedFeaturesTypeCheck(String constraint) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);

    compiler.compile(constraint);

    assertFalse(compiler.hasErrors(), () -> constraint + " errors: " + messages(compiler));
  }

  private static List<String> messages(MultiModelOCLCompiler compiler) {
    return compiler.getErrors().getErrors().stream().map(e -> e.getMessage()).toList();
  }

  /**
   * {@code uni { U1 { amount: EInt, tag: EString, ref: U1, other: U1 }, U2 { amount: EString, tag:
   * EString, ref: U2, other: U1 } }}.
   */
  private static EPackage createUniPackage() {
    EcoreFactory f = EcoreFactory.eINSTANCE;
    EPackage pkg = f.createEPackage();
    pkg.setName("uni");
    pkg.setNsPrefix("uni");
    pkg.setNsURI("http://multimodelocl.test/uni");
    EClass u1 = f.createEClass();
    u1.setName("U1");
    EClass u2 = f.createEClass();
    u2.setName("U2");
    pkg.getEClassifiers().addAll(List.of(u1, u2));
    attribute(u1, "amount", EcorePackage.Literals.EINT);
    attribute(u2, "amount", EcorePackage.Literals.ESTRING);
    attribute(u1, "tag", EcorePackage.Literals.ESTRING);
    attribute(u2, "tag", EcorePackage.Literals.ESTRING);
    reference(u1, "ref", u1);
    reference(u2, "ref", u2);
    reference(u1, "other", u1);
    reference(u2, "other", u1);
    return pkg;
  }

  private static void attribute(EClass owner, String name, EClassifier type) {
    EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
    attribute.setName(name);
    attribute.setEType(type);
    owner.getEStructuralFeatures().add(attribute);
  }

  private static void reference(EClass owner, String name, EClass type) {
    EReference reference = EcoreFactory.eINSTANCE.createEReference();
    reference.setName(name);
    reference.setEType(type);
    owner.getEStructuralFeatures().add(reference);
  }

  @org.junit.jupiter.api.Test
  void contextListIsNamedAsWritten() {
    List<tools.vitruv.multimodelocl.source.ConstraintUnit> units =
        tools.vitruv.multimodelocl.source.OclSourceSplitter.split(
                "context {edge::SubA,edge::SubB} inv shared: self.value > 0")
            .units();

    assertEquals(1, units.size());
    assertEquals("{edge::SubA, edge::SubB}", units.get(0).contextType());
  }

  @org.junit.jupiter.api.Test
  void unclosedContextListHasNoName() {
    List<tools.vitruv.multimodelocl.source.ConstraintUnit> units =
        tools.vitruv.multimodelocl.source.OclSourceSplitter.split(
                "context {edge::SubA, edge::SubB inv shared: Set{1}.size() > 0")
            .units();

    assertTrue(
        units.stream().allMatch(u -> u.contextType() == null || !u.contextType().contains("inv")),
        () -> units.stream().map(u -> u.contextType()).toList().toString());
  }
}
