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

import java.util.stream.Collectors;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.introspection.MirrorOperation;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * Evaluation of linguistic navigation (#32): mirrors created by {@code introspect()}, the
 * whitelisted {@code EObject} operations mapped to EMF with OCL♯ semantics ({@code null} → empty,
 * no EMF exception reaches the result, fixed order) and {@code element()}.
 *
 * <p>Model ({@link EdgeFixture}): {@code r1 { items: a1, b1, a2; others: o1, o2 }} and {@code r2 {
 * items: b2 }}; {@code a1.next = b1}, the other {@code next} references are unset. Each row is a
 * full constraint; the expected number is the count of violating context instances.
 */
class MirrorEvaluationTest {

  private EdgeFixture fx;

  @BeforeEach
  void createModel() {
    fx = EdgeFixture.create();
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      value = {
        // introspect() / element() round trip
        "context edge::Root inv: self.introspect().element() == self => 0",
        "context edge::Item inv: self.introspect().element() == self => 0",
        // eClass() is not wrapped: an ordinary Ecore object
        "context edge::Root inv: self.introspect().eClass().name == 'Root' => 0",
        "context edge::Item inv: self.introspect().eClass().name == 'SubA' => 2",
        // eContainer() / eContainingFeature(): null -> empty
        "context edge::Root inv: self.introspect().eContainer().isEmpty() => 0",
        "context edge::Root inv: self.introspect().eContainingFeature().isEmpty() => 0",
        "context edge::Item inv: self.introspect().eContainer().element()"
            + ".forAll(c | c.oclIsKindOf(edge::Root)) => 0",
        "context edge::Item inv: self.introspect().eContainer().element() == self.owner => 0",
        "context edge::Item inv: self.introspect().eContainingFeature().name"
            + ".includes('items') => 0",
        // eContents() in containment order (items before others, list order within)
        "context edge::Root inv: self.introspect().eContents().size() == 5 => 1",
        "context edge::Root inv: self.introspect().eContents().first().element()"
            + " == self.items.first() => 0",
        "context edge::Root inv: self.introspect().eContents().last().element()"
            + ".oclIsKindOf(edge::Other) => 1",
        "context edge::Root inv: self.introspect().eContents().element()"
            + ".oclAsType(edge::Item).name.at(3) == 'a2' or self.items.size() == 1 => 0",
        // eAllContents(): pre-order; the items contain nothing themselves
        "context edge::Root inv: self.introspect().eAllContents().size()"
            + " == self.introspect().eContents().size() => 0",
        "context edge::Item inv: self.introspect().eAllContents().isEmpty() => 0",
        // the same container's eAllContents() for every item (materialized once per evaluation)
        "context edge::Item inv: self.introspect().eContainer().eAllContents().size()"
            + " == self.introspect().eContainer().eContents().size() => 0",
        "context edge::Item inv: self.introspect().eContainer().eAllContents()"
            + ".includes(self.introspect()) => 0",
        // eAllContents() on a deeper tree (the edge metamodel itself): pre-order, so a feature's
        // contained generic type directly follows the feature
        "context edge::Root inv: self.introspect().eClass().ePackage.introspect().eAllContents()"
            + ".size() > self.introspect().eClass().ePackage.introspect().eContents().size() => 0",
        "context edge::Root inv: self.introspect().eClass().ePackage.introspect().eAllContents()"
            + ".at(3).eContainer() == self.introspect().eClass().ePackage.introspect()"
            + ".eAllContents().at(2) => 0",
        "context edge::Root inv: self.introspect().eClass().ePackage.introspect().eAllContents()"
            + ".at(2).eContainer() == self.introspect().eClass().ePackage.introspect()"
            + ".eAllContents().at(1) => 0",
        // mirror equality: two mirrors are equal iff they mirror the same element
        "context edge::Root inv: self.introspect() == self.introspect() => 0",
        "context edge::Root inv: self.introspect().eContents()"
            + ".includes(self.items.first().introspect()) => 0",
        "context edge::Root inv: self.introspect().eContents().eContainer().size() == 1 => 0",
        "context edge::Root inv: self.introspect().eContents().eContainer()"
            + ".includes(self.introspect()) => 0",
        // element() on a collection of mirrors unwraps element-wise
        "context edge::Root inv: self.introspect().eContents().element().size()"
            + " == self.items.size() + self.others.size() => 0"
      })
  void mirrorOperationsFollowEmf(String constraint, int expectedViolations) {
    assertViolations(
        new MultiModelOCLCompiler(fx.model().wrapper(), null), constraint, expectedViolations);
  }

  @Test
  void everyWhitelistedOperationHasARuntimeMapping() {
    assertEquals(
        MirrorOperationEvaluation.MAPPED_OPERATIONS,
        MirrorOperations.all().stream().map(MirrorOperation::name).collect(Collectors.toSet()));
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      value = {
        // single-valued attribute, read through a statically unknown feature and cast
        "context edge::Item inv: self.introspect().eClass().eAllAttributes"
            + ".select(a | a.name == 'value')"
            + ".forAll(a | self.introspect().eGet(a).oclAsType(Integer).sum() == self.value) => 0",
        // unset single-valued reference -> empty (only a1.next is set)
        "context edge::Item inv: self.introspect().eClass().eAllReferences"
            + ".select(r | r.name == 'next').forAll(r | self.introspect().eGet(r).isEmpty()) => 1",
        // many-valued feature -> collection; an EReference argument yields mirrors (the static
        // type Bag(Mirror(ecore::EObject)) must match the runtime values, so element() works)
        "context edge::Root inv: self.introspect().eClass().eAllReferences"
            + ".select(r | r.name == 'items')"
            + ".forAll(r | self.introspect().eGet(r).element().size() == self.items.size()) => 0",
        "context edge::Root inv: self.introspect().eClass().eAllReferences"
            + ".select(r | r.name == 'items')"
            + ".forAll(r | self.introspect().eGet(r).eContainer().element()"
            + ".forAll(c | c == self)) => 0",
        // a feature only known as EStructuralFeature yields plain values: the cast decides
        "context edge::Root inv: self.introspect().eClass().eAllStructuralFeatures"
            + ".select(f | f.name == 'items')"
            + ".forAll(f | self.introspect().eGet(f).oclAsType(ecore::EObject).size()"
            + " == self.items.size()) => 0",
        "context edge::Root inv: self.introspect().eClass().eAllStructuralFeatures"
            + ".select(f | f.name == 'items')"
            + ".forAll(f | self.introspect().eGet(f).oclAsType(edge::SubA).size() == 2) => 1",
        "context edge::Root inv: self.introspect().eClass().eAllStructuralFeatures"
            + ".select(f | f.name == 'items')"
            + ".forAll(f | self.introspect().eGet(f).oclAsType(String).isEmpty()) => 0",
        "context edge::Root inv: self.introspect().eClass().eAllStructuralFeatures"
            + ".select(f | f.name == 'items')"
            + ".forAll(f | self.introspect().eGet(f).oclAsType(ecore::EObject)"
            + ".introspect().element().size() == self.items.size()) => 0",
        // a cast to ecore::EObject keeps the runtime class for later type tests
        "context edge::Root inv: self.introspect().eClass().eAllStructuralFeatures"
            + ".select(f | f.name == 'items')"
            + ".forAll(f | self.introspect().eGet(f).oclAsType(ecore::EObject)"
            + ".select(o | o.oclIsKindOf(edge::SubA)).size() == 2) => 1",
        "context edge::Root inv: self.introspect().eClass().eAllStructuralFeatures"
            + ".select(f | f.name == 'items')"
            + ".forAll(f | self.introspect().eGet(f).oclAsType(ecore::EObject)"
            + ".select(o | o.oclIsTypeOf(edge::SubB)).size() == 1) => 0",
        // checked cast of data values: wrong primitive type -> empty
        "context edge::Item inv: self.introspect().eClass().eAllAttributes"
            + ".select(a | a.name == 'name')"
            + ".forAll(a | self.introspect().eGet(a).oclAsType(Integer).isEmpty()) => 0",
        "context edge::Item inv: self.introspect().eClass().eAllAttributes"
            + ".select(a | a.name == 'name')"
            + ".forAll(a | self.introspect().eGet(a).oclAsType(String).size() == 1) => 0",
        // a feature that does not belong to the receiver's class -> empty, no EMF exception
        "context edge::Root inv: edge::SubA.allInstances().introspect().eClass().eAllAttributes"
            + ".forAll(f | self.introspect().eGet(f).isEmpty()) => 0",
        // every model element is an ecore::EObject
        "context edge::Item inv: self.oclIsKindOf(ecore::EObject) => 0"
      })
  void eGetHasOclSemantics(String constraint, int expectedViolations) {
    assertViolations(
        new MultiModelOCLCompiler(fx.model().wrapper(), null), constraint, expectedViolations);
  }

  /**
   * {@code @pre} after a meta-level step reads the pre-state. The transaction moves {@code a2} from
   * {@code r1} to {@code r2} and raises {@code a1.extra} from 1 to 5.
   */
  @Nested
  class AtPre {

    private PreState preState;

    @BeforeEach
    void recordTransaction() {
      preState =
          fx.model()
              .edit(
                  () -> {
                    EObject a1 = fx.find("a1");
                    a1.eSet(EdgeFixture.feature(a1, "extra"), 5);
                    EdgeFixture.list(fx.root(2), "items").add(fx.find("a2"));
                  });
    }

    @ParameterizedTest(name = "{0} -> {1} violations")
    @CsvSource(
        delimiterString = "=>",
        value = {
          // eContents()@pre / eAllContents()@pre: r1 had 5 children, r2 had 1
          "context edge::Root::op() post: self.introspect().eContents()@pre.size() == 5 => 1",
          "context edge::Root::op() post: self.introspect().eContents().size() == 4 => 1",
          "context edge::Root::op() post: self.introspect().eContents()@pre.size()"
              + " == self.introspect().eContents().size() => 2",
          "context edge::Root::op() post: self.introspect().eAllContents()@pre.size()"
              + " == self.introspect().eContents()@pre.size() => 0",
          // untouched deeper tree: the pre-state walk equals the live one, in the same order
          "context edge::Root::op() post: self.introspect().eClass().ePackage.introspect()"
              + ".eAllContents()@pre.size()"
              + " == self.introspect().eClass().ePackage.introspect().eAllContents().size() => 0",
          "context edge::Root::op() post: self.introspect().eClass().ePackage.introspect()"
              + ".eAllContents()@pre.at(3)"
              + " == self.introspect().eClass().ePackage.introspect().eAllContents().at(3) => 0",
          "context edge::Root::op() post: self.introspect().eClass().ePackage.introspect()"
              + ".eContents()@pre.last()"
              + " == self.introspect().eClass().ePackage.introspect().eContents().last() => 0",
          // eContainer()@pre / eContainingFeature()@pre: only a2 moved
          "context edge::Item::op() post: self.introspect().eContainer()@pre"
              + " == self.introspect().eContainer() => 1",
          // the pre-state container of a2 is r1, which had 5 children; b2's is r2 with 1
          "context edge::Item::op() post: self.introspect().eContainer()@pre.eContents()@pre.size()"
              + " == 5 => 1",
          "context edge::Item::op() post: self.introspect().eContainingFeature()@pre.name"
              + ".includes('items') => 0",
          // introspect()@pre and eClass()@pre: the identity and class of an element never change
          "context edge::Item::op() post: self.introspect()@pre == self.introspect() => 0",
          "context edge::Item::op() post: self.introspect().eClass()@pre =="
              + " self.introspect().eClass() => 0",
          // eGet(f)@pre: a1.extra was 1
          "context edge::SubA::op() post: self.introspect().eClass().eAllAttributes"
              + ".select(a | a.name == 'extra')"
              + ".forAll(a | self.introspect().eGet(a)@pre.oclAsType(Integer).sum()"
              + " == self.extra@pre) => 0",
          "context edge::SubA::op() post: self.introspect().eClass().eAllAttributes"
              + ".select(a | a.name == 'extra')"
              + ".forAll(a | self.introspect().eGet(a)@pre.oclAsType(Integer).sum()"
              + " == self.extra) => 1",
          // eGet(r)@pre on a many-valued containment: r1.items had 3 elements
          "context edge::Root::op() post: self.introspect().eClass().eAllReferences"
              + ".select(r | r.name == 'items')"
              + ".forAll(r | self.introspect().eGet(r)@pre.size() == self.items@pre.size()) => 0"
        })
    void preStateIsRead(String constraint, int expectedViolations) {
      assertViolations(
          new MultiModelOCLCompiler(fx.model().wrapper(), null, preState),
          constraint,
          expectedViolations);
    }
  }

  private static void assertViolations(
      MultiModelOCLCompiler compiler, String constraint, int expectedViolations) {
    compiler.compile(constraint.replace('\'', '"'));

    assertFalse(compiler.hasErrors(), () -> "errors: " + compiler.getErrors().getErrors());
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }
}
