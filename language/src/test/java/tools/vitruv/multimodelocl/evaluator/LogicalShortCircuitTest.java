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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.vitruv.multimodelocl.common.CompileError;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * {@code and}, {@code or} and {@code implies} skip their right operand when the left one already
 * decides the result and the right one cannot report an error, so its (possibly expensive)
 * evaluation, here a lookup over all instances, is not paid.
 */
class LogicalShortCircuitTest {

  /** Compiles and evaluates {@code constraint}; the number of skipped decided operands. */
  private static int skippedOperands(String constraint) {
    MultiModelOCLCompiler compiler =
        new MultiModelOCLCompiler(EdgeFixture.create().model().wrapper(), null);
    compiler.compile(constraint);
    assertFalse(
        compiler.hasErrors(),
        () ->
            "errors: "
                + compiler.getErrors().getErrors().stream().map(CompileError::getMessage).toList());
    assertNotNull(compiler.getLastEvaluator(), "evaluated");
    return compiler.getLastEvaluator().getSkippedOperandCount();
  }

  private static final String LOOKUP = "edge::Other.allInstances().exists(o | o.amount > 0)";

  @Test
  void undecidedLeftOperandEvaluatesTheRightOne() {
    assertEquals(0, skippedOperands("context edge::SubA inv: self.value > 0 and " + LOOKUP));
  }

  @Test
  void errorProneCodeElsewhereInTheConstraintDoesNotPreventSkipping() {
    // matches() may report an invalid pattern, but it is not part of the skipped operand
    assertTrue(
        skippedOperands(
                "context edge::SubA inv: (self.value < 0 and "
                    + LOOKUP
                    + ") or self.name.matches(\"a.*\")")
            > 0,
        "the right operand of 'and' must not be evaluated");
  }

  @Test
  void errorProneLetValueStillPreventsSkipping() {
    // the let value is evaluated lazily and may be forced inside the operand
    assertEquals(
        0,
        skippedOperands(
            "context edge::SubA inv: let m = self.name.matches(\"a.*\") in self.value < 0 and ("
                + LOOKUP
                + " and m)"),
        "an operand that may force an error-prone let value is evaluated");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "self.value < 0 and LOOKUP",
        "self.value < 0 implies LOOKUP",
        "self.value > 0 or LOOKUP"
      })
  void decidedLeftOperandSkipsTheRightOne(String body) {
    // both SubA instances decide the left operand, so both skip the right one
    assertEquals(2, skippedOperands("context edge::SubA inv: " + body.replace("LOOKUP", LOOKUP)));
  }
}
