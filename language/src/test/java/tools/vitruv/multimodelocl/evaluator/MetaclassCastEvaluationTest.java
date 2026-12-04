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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * {@code oclAsType} between classes: an upcast always succeeds, a downcast is empty for an element
 * of another class (its type is optional), a cast to a class no element can have is rejected. An
 * empty constraint result is a violation (OCL♯): the two SubB items violate a comparison on their
 * empty downcast, and the three items without {@code next} an implication whose consequent is empty
 * ({@code false implies []} is {@code []}). The fixture holds the items a1, a2 ({@code SubA}) and
 * b1, b2 ({@code SubB}); only a1 has a {@code next}, b1.
 */
class MetaclassCastEvaluationTest {

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      textBlock =
          """
          self.oclAsType(edge::SubA).notEmpty()                                  => 2
          self.oclAsType(edge::SubA).isEmpty() == self.oclIsKindOf(edge::SubB)   => 0
          self.oclAsType(edge::SubA).extra >= 0                                  => 2
          self.oclAsType(edge::Item).notEmpty()                                  => 0
          self.oclAsType(ecore::EObject).notEmpty()                              => 0
          self.refs.oclAsType(edge::SubB).size() <= self.refs.size()             => 0
          self.next.oclAsType(edge::SubA).notEmpty() implies self.next.oclIsKindOf(edge::SubA) => 3
          self.next.oclAsType(edge::SubA).notEmpty()                             => 4
          self.next.oclAsType(edge::SubB).notEmpty()                             => 3
          """)
  void castResult(String body, int violations) {
    MultiModelOCLCompiler compiler = compile("context edge::Item inv: " + body);

    assertFalse(compiler.hasErrors(), () -> body + " " + compiler.getErrors().getErrors());
    assertEquals(violations, compiler.getLastEvaluator().getViolationRecords().size(), body);
  }

  @Test
  void castBetweenUnrelatedClassesIsRejected() {
    MultiModelOCLCompiler compiler =
        compile("context edge::SubA inv: self.oclAsType(edge::SubB).notEmpty()");

    assertTrue(compiler.hasErrors());
    assertTrue(
        compiler.getErrors().getErrors().stream()
            .anyMatch(e -> e.getMessage().startsWith("Cannot cast edge::SubA to unrelated type")),
        () -> compiler.getErrors().getErrors().toString());
  }

  private static MultiModelOCLCompiler compile(String source) {
    MultiModelOCLCompiler compiler =
        new MultiModelOCLCompiler(EdgeFixture.create().model().wrapper(), null);
    compiler.compile(source);
    return compiler;
  }
}
