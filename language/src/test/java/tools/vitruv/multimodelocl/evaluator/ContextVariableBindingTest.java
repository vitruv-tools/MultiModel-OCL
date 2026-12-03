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

import java.nio.file.Path;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.TestModels;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.result.ConstraintResult;

/**
 * Characterizes how the evaluator binds the variables of a classifier context: {@code self} is
 * rebound for every instance (also when a lazy value refers to it), and operation parameters are
 * bound to an empty value because no argument is ever supplied.
 */
class ContextVariableBindingTest {

  private static final Path CAD_ECORE = Path.of("src/test/resources/test-metamodels/cad.ecore");
  private static final Path CAD_INSTANCE = Path.of("brake_disc_and_caliper_plate.cad");
  private static final Path BRAKESYSTEM_ECORE =
      Path.of("src/test/resources/test-metamodels/brakesystem.ecore");
  private static final Path BRAKESYSTEM_INSTANCE = Path.of("brakesystem.brakesystem");

  private static ConstraintResult evalCad(String constraint) {
    ConstraintResult result =
        MultiModelOclEngine.forFiles(new Path[] {CAD_ECORE}, new Path[] {CAD_INSTANCE})
            .withModelDirectory(TestModels.DIRECTORY)
            .evaluate(constraint);
    assertThat(result.isSuccess()).as(result.toDetailedErrorString()).isTrue();
    return result;
  }

  private static ConstraintResult evalBrakeSystem(String constraint) {
    ConstraintResult result =
        MultiModelOclEngine.forFiles(
                new Path[] {BRAKESYSTEM_ECORE}, new Path[] {BRAKESYSTEM_INSTANCE})
            .withModelDirectory(TestModels.DIRECTORY)
            .evaluate(constraint);
    assertThat(result.isSuccess()).as(result.toDetailedErrorString()).isTrue();
    return result;
  }

  @Test
  void selfIsReboundForEveryInstance() {
    ConstraintResult result =
        evalCad("context cad::Namespace inv: self.id == \"id3_front_brake_disc\"");

    assertOnlyCaliperViolates(result);
  }

  @Test
  void lazyValueReferringToSelfSeesTheCurrentInstance() {
    ConstraintResult result =
        evalCad(
            """
            context cad::Namespace inv:
              let same = cad::Namespace.allInstances().select(n | n.id == self.id) in
              same.first().id == "id3_front_brake_disc"
            """);

    assertOnlyCaliperViolates(result);
  }

  /** The lazy let value is consumed only partly, for every instance anew. */
  @Test
  void partlyConsumedLazyLetValueIsEvaluatedAnewForEveryInstance() {
    ConstraintResult result =
        evalCad(
            """
            context cad::Namespace inv:
              let same = cad::Namespace.allInstances().select(n | n.id == self.id) in
              same.exists(n | n.id == "id3_front_brake_disc")
            """);

    assertOnlyCaliperViolates(result);
  }

  /**
   * The evaluator binds operation parameters to an empty value: a constraint check has no call to
   * take arguments from. Evaluated with the model as its own pre-state, so the {@code pre} and
   * {@code post} blocks run instead of being skipped.
   */
  @Test
  void operationParameterEvaluatesToAnEmptyValue() {
    ConstraintResult result =
        MultiModelOclEngine.forFiles(
                new Path[] {BRAKESYSTEM_ECORE},
                new Path[] {BRAKESYSTEM_INSTANCE},
                new Path[] {BRAKESYSTEM_INSTANCE})
            .withModelDirectory(TestModels.DIRECTORY)
            .evaluate(
                """
                context brakesystem::BrakeDisk::inspect(thresholds: Set(Integer)): Integer
                pre: thresholds.isEmpty() and thresholds.size() == 0
                post: thresholds.size() == 0
                """);

    assertThat(result.isSuccess()).as(result.toDetailedErrorString()).isTrue();
    assertThat(result.getWarnings()).as(result.toDetailedErrorString()).isEmpty();
    assertThat(result.isSatisfied()).as(result.toDetailedErrorString()).isTrue();
  }

  private static void assertOnlyCaliperViolates(ConstraintResult result) {
    assertThat(result.getViolations()).hasSize(1);
    EObject violating = result.getViolations().get(0).instance();
    assertThat(violating.eGet(violating.eClass().getEStructuralFeature("id")))
        .isEqualTo("id3_front_left_caliper");
  }
}
