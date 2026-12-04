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

import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * The mirror operations on the state of an element that the other reflective operations cannot
 * show: {@code eIsSet(f)} (eGet returns the default value for an unset feature), {@code eIsProxy()}
 * and {@code eResource()}.
 *
 * <p>Model ({@link EdgeFixture}): {@code edge1.edge: r1 { items: a1, b1, a2; others: o1, o2 }},
 * {@code edge2.edge: r2 { items: b2 }}; only {@code a1.next} is set; the transient {@code
 * Item.cache} and {@code Root.tags} are set nowhere.
 */
class MirrorStateOperationsTest {

  private static final String NEXT =
      "self.introspect().eClass().eAllReferences.select(r | r.name == 'next')";

  private EdgeFixture fx;

  @BeforeEach
  void createModel() {
    fx = EdgeFixture.create();
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // eIsSet: only a1.next is set
        "context edge::Item inv: " + NEXT + ".forAll(r | self.introspect().eIsSet(r)) => 3",
        "context edge::Item inv: self.introspect().eClass().eAllAttributes"
            + ".select(a | a.name == 'cache').forAll(a | not self.introspect().eIsSet(a)) => 0",
        "context edge::Item inv: self.introspect().eClass().eAllAttributes"
            + ".select(a | a.name == 'name').forAll(a | self.#eIsSet(a)#) => 0",
        "context edge::Root inv: self.introspect().eClass().eAllAttributes"
            + ".select(a | a.name == 'tags').forAll(a | not self.introspect().eIsSet(a)) => 0",
        // a feature that does not belong to the class is not set
        "context edge::Item inv: not self.introspect()"
            + ".eIsSet(edge::Root.eStructuralFeatures.first()) => 0",
        // eIsProxy: everything is resolved
        "context edge::Item inv: not self.introspect().eIsProxy() => 0",
        "context edge::Root inv: self.introspect().eContents().eIsProxy().excludes(true) => 0",
        // eResource: the model file
        "context edge::Root inv: self.introspect().eResource().includes('memory:/edge1.edge')"
            + " => 1",
        "context edge::Item inv: self.#eResource()#.size() == 1 => 0",
        "context edge::Item inv: self.#eResource()# == self.#eContainer()#.oclAsType(edge::Root)"
            + ".introspect().eResource() => 0"
      })
  void stateOperations(String constraint, int expectedViolations) {
    assertViolations(
        new MultiModelOCLCompiler(fx.model().wrapper(), null), constraint, expectedViolations);
  }

  /** eIsSet(f)@pre: whether the feature was set at transaction start (a2.next is set now). */
  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        "context edge::Item::op() post: "
            + NEXT
            + ".forAll(r | self.introspect().eIsSet(r)@pre) => 3",
        "context edge::Item::op() post: " + NEXT + ".forAll(r | self.introspect().eIsSet(r)) => 2"
      })
  void isSetInThePreState(String constraint, int expectedViolations) {
    PreState preState =
        fx.model()
            .edit(
                () -> {
                  EObject a2 = fx.find("a2");
                  a2.eSet(EdgeFixture.feature(a2, "next"), fx.find("b1"));
                });
    assertViolations(
        new MultiModelOCLCompiler(fx.model().wrapper(), null, preState),
        constraint,
        expectedViolations);
  }

  private static void assertViolations(
      MultiModelOCLCompiler compiler, String constraint, int expectedViolations) {
    compiler.compile(constraint.replace('\'', '"'));

    assertFalse(
        compiler.hasErrors(),
        () ->
            constraint
                + " errors: "
                + compiler.getErrors().getErrors().stream().map(e -> e.getMessage()).toList());
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }
}
