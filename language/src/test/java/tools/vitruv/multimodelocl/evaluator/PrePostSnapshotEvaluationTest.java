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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.result.ConstraintResult;
import tools.vitruv.multimodelocl.result.Violation;
import tools.vitruv.multimodelocl.result.Warning;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * The standard OCL semantics of {@code pre}/{@code post} with a pre-state model: invariants and
 * {@code post} blocks are evaluated on the post-state, {@code pre} blocks on the pre-state; {@code
 * oclIsNew()} holds for objects without a pre-state counterpart.
 *
 * <p>The edit between the states adds the item {@code a3} (value 1) to the first root, raises
 * {@code a1} from 5 to 9 and deletes {@code b2} (value 9). Items before: a1 5, b1 3, a2 7, b2 9;
 * after: a1 9, b1 3, a2 7, a3 1.
 */
class PrePostSnapshotEvaluationTest {

  private EdgeFixture fx;
  private PreState preState;
  private EObject preB2;

  @BeforeEach
  void edit() {
    fx = EdgeFixture.create();
    preState =
        fx.model()
            .edit(
                () -> {
                  EObject a1 = fx.find("a1");
                  a1.eSet(EdgeFixture.feature(a1, "value"), 9);
                  EdgeFixture.list(fx.root(1), "items").add(EdgeFixture.item("SubA", "a3", 1));
                  EdgeFixture.list(fx.root(2), "items").clear();
                });
    preB2 =
        preState.model().getAllRootObjects().stream()
            .flatMap(root -> EdgeFixture.list(root, "items").stream())
            .map(EObject.class::cast)
            .filter(o -> "b2".equals(o.eGet(EdgeFixture.feature(o, "name"))))
            .findFirst()
            .orElseThrow();
  }

  private ConstraintResult eval(String constraint) {
    ConstraintResult result =
        MultiModelOclEngine.forModel(fx.model(), preState).evaluate(constraint);
    assertThat(result.isSuccess()).as(result.toDetailedErrorString()).isTrue();
    assertThat(result.getWarnings())
        .extracting(Warning::getType)
        .doesNotContain(Warning.WarningType.PRE_POST_SKIPPED);
    return result;
  }

  private static List<Object> violatingNames(ConstraintResult result) {
    return result.getViolations().stream()
        .map(Violation::instance)
        .map(o -> o.eGet(EdgeFixture.feature(o, "name")))
        .toList();
  }

  @ParameterizedTest(name = "{0} -> {1}")
  @CsvSource(
      delimiterString = "=>",
      value = {
        // invariants: post-state only (b2 is gone, a1 is 9 now)
        "context edge::Item inv: self.value < 9 => a1",
        // pre: pre-state only (a1 was 5, b2 was 9)
        "context edge::Item::op() pre: self.value < 9 => b2",
        // post: post-state, @pre reads the matched pre-state object
        "context edge::Item::op() post: self.value == self.value@pre => a1 a3",
        // OCL#: a new object's value@pre is empty, so is the comparison and the 'or' (a violation)
        "context edge::Item::op() post: self.value@pre <= self.value or self.oclIsNew() => a3",
        // oclIsNew(): a3 has no pre-state counterpart
        "context edge::Item::op() post: not self.oclIsNew() => a3",
        "context edge::Item::op() post: self.oclIsNew() implies self.value == 1 => ''",
        // a removed and re-added list differs from the pre-state one
        "context edge::Root::op() post: self.items@pre.size() == self.items.size() => r",
      })
  void blocksAreEvaluatedOnTheirState(String constraint, String expected) {
    ConstraintResult result = eval(constraint.replace('\'', '"'));

    List<String> names = expected.isBlank() ? List.of() : List.of(expected.split(" "));
    if (names.equals(List.of("r"))) {
      // both roots changed their number of items
      assertThat(result.getViolations()).hasSize(2);
    } else {
      assertThat(violatingNames(result)).containsExactlyInAnyOrderElementsOf(names);
    }
  }

  @Test
  void aPreBlockViolationNamesThePreStateObject() {
    ConstraintResult result = eval("context edge::Item::op() pre: self.value < 9");

    assertThat(result.getViolations()).extracting(Violation::instance).containsExactly(preB2);
  }

  @Test
  void withoutAPreStatePrePostBlocksAreSkipped() {
    ConstraintResult result =
        MultiModelOclEngine.forModel(fx.model())
            .evaluate("context edge::Item::op() pre: false post: false");

    assertThat(result.isSatisfied()).isTrue();
    assertThat(result.getWarnings())
        .extracting(Warning::getType)
        .contains(Warning.WarningType.PRE_POST_SKIPPED);
  }

  @Test
  void anUnchangedModelSatisfiesItsFrameConditions() {
    PreState unchanged = fx.model().edit(() -> {});

    ConstraintResult result =
        MultiModelOclEngine.forModel(fx.model(), unchanged)
            .evaluate(
                "context edge::Item::op() post: self.value == self.value@pre and not"
                    + " self.oclIsNew()");

    assertThat(result.isSatisfied()).as(result.toDetailedErrorString()).isTrue();
  }
}
