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

import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * {@code @pre} on a deleted non-leaf element: the change recorder also records the removal of each
 * child of a deleted element, although the deleted element still holds its children in memory.
 * Undoing those removals must not re-insert a child that the current list still contains, or the
 * pre-state list holds it twice.
 *
 * <p>Before the transaction {@code b2.next} (in {@code r2}) points to {@code b1} (in {@code r1});
 * the transaction deletes {@code r1} with its whole subtree ({@code a1, b1, a2, o1, o2}). The
 * deleted subtree is reached from {@code r2} through {@code self.items.next@pre}.
 */
class AtPreDeletedSubtreeTest {

  private static final String DELETED_ROOT = "self.items.next@pre.introspect().eContainer()@pre";

  private EdgeFixture fx;
  private PreState preState;

  @BeforeEach
  void recordTransaction() {
    fx = EdgeFixture.create();
    EObject b2 = fx.find("b2");
    b2.eSet(EdgeFixture.feature(b2, "next"), fx.find("b1"));
    EObject r1 = fx.root(1);
    EdgeFixture.list(r1, "tags").addAll(List.of("t", "t"));
    preState = fx.model().edit(() -> EcoreUtil.delete(r1, true));
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      value = {
        // reaching the deleted subtree at all
        "self.items.next@pre.name.includes('b1') => 0",
        DELETED_ROOT + ".size() == 1 => 0",
        // r1.items was [a1, b1, a2] and r1.others [o1, o2]: each child exactly once
        DELETED_ROOT + ".element().oclAsType(edge::Root).items@pre.size() == 3 => 0",
        DELETED_ROOT + ".element().oclAsType(edge::Root).others@pre.size() == 2 => 0",
        // ... also in a non-unique list of the deleted element
        DELETED_ROOT + ".element().oclAsType(edge::Root).tags@pre.size() == 2 => 0",
        DELETED_ROOT + ".eContents()@pre.size() == 5 => 0",
        DELETED_ROOT + ".eAllContents()@pre.size() == 5 => 0",
        DELETED_ROOT
            + ".forAll(r | r.eClass().eAllReferences.select(f | f.name == 'items')"
            + ".forAll(f | r.eGet(f)@pre.size() == 3)) => 0",
        // the order of the pre-state list is the original one
        DELETED_ROOT + ".element().oclAsType(edge::Root).items@pre.name.first() == 'a1' => 0",
        DELETED_ROOT + ".element().oclAsType(edge::Root).items@pre.name.last() == 'a2' => 0"
      })
  void deletedChildrenAreNotDuplicated(String constraint, int expectedViolations) {
    MultiModelOCLCompiler compiler =
        new MultiModelOCLCompiler(fx.model().wrapper(), null, preState);

    compiler.compile("context edge::Root::op() post: " + constraint.replace('\'', '"'));

    assertFalse(compiler.hasErrors(), () -> "errors: " + compiler.getErrors().getErrors());
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }
}
