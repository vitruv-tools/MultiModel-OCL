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

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.common.CompileError;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * Which kinds of parse-tree nodes the evaluator trusts not to report an error, observed through the
 * logical short circuit: the right operand of {@code self.value < 0 and R} is skipped only if
 * nothing in it (or in a {@code let} initializer of the constraint) can report one. {@code R}
 * always contains a lookup that is true, so the only operand the evaluator may skip is {@code R}
 * itself.
 */
class ErrorFreeAnalysisTest {

  private static final String LOOKUP = "edge::Other.allInstances().exists(o | o.amount > 0)";

  private static boolean rightOperandSkipped(String constraint) {
    MultiModelOCLCompiler compiler =
        new MultiModelOCLCompiler(EdgeFixture.create().model().wrapper(), null);
    try {
      compiler.compile(constraint);
    } catch (NumberFormatException e) {
      // An integer literal outside the int range throws when it is evaluated; every such case puts
      // the literal behind the lookup (or forces it through a let), so throwing means evaluated.
      return false;
    }
    assertFalse(
        compiler.hasErrors(),
        () ->
            "errors: "
                + compiler.getErrors().getErrors().stream().map(CompileError::getMessage).toList());
    return compiler.getLastEvaluator().getSkippedOperandCount() > 0;
  }

  @ParameterizedTest(name = "{0} -> skipped: {1}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '`',
      textBlock =
          """
          true                                                         => true
          self.value == 5                                              => true
          self.value != 5                                              => true
          self.value <= 5                                              => true
          self.name.size() > 0                                         => true
          self.name.substring(1, 2) == "a"                             => true
          self.value < 2147483647                                      => true
          self.value < 30000000000000000000                            => false
          self.value > 2.5                                             => true
          self.value < 1e3                                             => true
          let k = 1 in k > 0                                           => true
          Sequence{1, 2}.includes(1)                                   => true
          self.name.matches("a.*")                                     => false
          Sequence{1}.append(2).size() > 0                             => false
          Sequence{1, 2}.iterate(i; acc: Integer = 0 | acc + i) > 0    => false
          self.next.name == "b1"                                       => true
          self.next.value > 0                                          => false
          self.value / 2 > 0                                           => false
          Sequence{1, 2}.select(i | i > 5).first() > 0                 => false
          self.oclAsType(OclAny) == self                               => false
          """)
  void nodeKindInTheRightOperand(String expression, boolean skipped) {
    assertEquals(
        skipped,
        rightOperandSkipped(
            "context edge::SubA inv: self.value < 0 and (" + LOOKUP + " and " + expression + ")"));
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '`',
      textBlock =
          """
          self.value >= 0 or (LOOKUP and self.value == 5)              => true
          self.value >= 0 or (LOOKUP and self.name.matches("a.*"))     => false
          self.value < 0 implies (LOOKUP and self.value == 5)          => true
          self.value < 0 implies (LOOKUP and self.name.matches("a.*")) => false
          """)
  void otherLogicalOperators(String body, boolean skipped) {
    assertEquals(
        skipped, rightOperandSkipped("context edge::SubA inv: " + body.replace("LOOKUP", LOOKUP)));
  }

  @ParameterizedTest(name = "{0} -> skipped: {1}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '`',
      textBlock =
          """
          self.name.matches("a.*")                                     => true
          Sequence{1}.append(2).size() > 0                             => false
          Sequence{1, 2}.iterate(i; acc: Integer = 0 | acc + i) > 0    => false
          """)
  void nodeKindElsewhereInTheConstraint(String expression, boolean skipped) {
    assertEquals(
        skipped,
        rightOperandSkipped(
            "context edge::SubA inv: (self.value < 0 and " + LOOKUP + ") or " + expression));
  }

  @ParameterizedTest(name = "let {0} -> skipped: {1}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '`',
      textBlock =
          """
          self.value > 0                                               => true
          self.name.matches("a.*")                                     => false
          self.value < 30000000000000000000                            => false
          """)
  void letInitializer(String initializer, boolean skipped) {
    assertEquals(
        skipped,
        rightOperandSkipped(
            "context edge::SubA inv: let m = "
                + initializer
                + " in self.value < 0 and ("
                + LOOKUP
                + " and m)"));
  }
}
