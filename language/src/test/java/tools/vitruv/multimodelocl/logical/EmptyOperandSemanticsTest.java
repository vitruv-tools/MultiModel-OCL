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

package tools.vitruv.multimodelocl.logical;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.ParseTree;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.DummyTestSpecification;
import tools.vitruv.multimodelocl.MultiModelOCLLexer;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.evaluator.value.Value;

/**
 * Operators applied to "no value" (the empty collection {@code []}), following OCL♯ (Steimann,
 * Clarisó, Gogolla: Meet OCL♯, SoSyM 2025, Fig. 3 and 4): a binary operator yields {@code [ε₁ ⊗
 * ε₂]} if both operands are single values and {@code []} otherwise, so "no value" propagates
 * through {@code and}, {@code or}, {@code xor}, {@code implies}, {@code not}, the ordering
 * comparisons and arithmetic; {@code if} with an empty condition is {@code []}; equality is total
 * ({@code [] = [x]} is {@code false}, {@code [] = []} is {@code true}).
 */
class EmptyOperandSemanticsTest extends DummyTestSpecification {

  /** An expression of type {@code ¿Boolean?} that evaluates to {@code []}. */
  private static final String NO_BOOL = "Sequence{true}.select(b | false).first()";

  /** An expression of type {@code ¿Integer?} that evaluates to {@code []}. */
  private static final String NO_INT = "Sequence{1}.select(i | false).first()";

  /** Parses a full expression (the default entry point stops before infix operators). */
  @Override
  protected ParseTree parse(String input) {
    MultiModelOCLLexer lexer = new MultiModelOCLLexer(CharStreams.fromString(input));
    return new MultiModelOCLParser(new CommonTokenStream(lexer)).expCS();
  }

  private void assertNoValue(String expression) {
    Value result = compile(expression);
    assertTrue(result.isEmpty(), () -> expression + " should be [] but was " + result);
  }

  // ==================== not ====================

  @Test
  void notOfNoValueIsNoValue() {
    assertNoValue("not " + NO_BOOL);
  }

  // ==================== and ====================

  @Test
  void trueAndNoValueIsNoValue() {
    assertNoValue("true and " + NO_BOOL);
  }

  @Test
  void falseAndNoValueIsNoValue() {
    assertNoValue("false and " + NO_BOOL);
  }

  @Test
  void noValueAndFalseIsNoValue() {
    assertNoValue(NO_BOOL + " and false");
  }

  @Test
  void falseAndSingleValueStillShortCircuitsToFalse() {
    assertSingleBool(compile("false and (1 < 2)"), false);
  }

  // ==================== or ====================

  @Test
  void trueOrNoValueIsNoValue() {
    assertNoValue("true or " + NO_BOOL);
  }

  @Test
  void falseOrNoValueIsNoValue() {
    assertNoValue("false or " + NO_BOOL);
  }

  @Test
  void trueOrSingleValueStillShortCircuitsToTrue() {
    assertSingleBool(compile("true or (1 < 2)"), true);
  }

  // ==================== xor ====================

  @Test
  void trueXorNoValueIsNoValue() {
    assertNoValue("true xor " + NO_BOOL);
  }

  @Test
  void noValueXorFalseIsNoValue() {
    assertNoValue(NO_BOOL + " xor false");
  }

  // ==================== implies ====================

  @Test
  void trueImpliesNoValueIsNoValue() {
    assertNoValue("true implies " + NO_BOOL);
  }

  @Test
  void falseImpliesNoValueIsNoValue() {
    assertNoValue("false implies " + NO_BOOL);
  }

  @Test
  void noValueImpliesTrueIsNoValue() {
    assertNoValue(NO_BOOL + " implies true");
  }

  @Test
  void falseImpliesSingleValueStillShortCircuitsToTrue() {
    assertSingleBool(compile("false implies (1 < 2)"), true);
  }

  // ==================== equality (total) ====================

  @Test
  void noValueEqualsValueIsFalse() {
    assertSingleBool(compile(NO_INT + " == 1"), false);
  }

  @Test
  void valueEqualsNoValueIsFalse() {
    assertSingleBool(compile("1 == " + NO_INT), false);
  }

  @Test
  void noValueEqualsNoValueIsTrue() {
    assertSingleBool(compile(NO_INT + " == " + NO_INT), true);
  }

  @Test
  void noValueNotEqualsValueIsTrue() {
    assertSingleBool(compile(NO_INT + " != 1"), true);
  }

  @Test
  void noValueNotEqualsNoValueIsFalse() {
    assertSingleBool(compile(NO_INT + " != " + NO_INT), false);
  }

  @Test
  void noBoolEqualsTrueIsFalse() {
    assertSingleBool(compile(NO_BOOL + " == true"), false);
  }

  // ==================== ordering comparisons ====================

  @Test
  void noValueLessThanValueIsNoValue() {
    assertNoValue(NO_INT + " < 1");
  }

  @Test
  void valueLessThanOrEqualNoValueIsNoValue() {
    assertNoValue("1 <= " + NO_INT);
  }

  @Test
  void noValueGreaterThanValueIsNoValue() {
    assertNoValue(NO_INT + " > 1");
  }

  @Test
  void valueGreaterThanOrEqualNoValueIsNoValue() {
    assertNoValue("1 >= " + NO_INT);
  }

  // ==================== arithmetic (already OCL♯) ====================

  @Test
  void noValuePlusValueIsNoValue() {
    assertNoValue(NO_INT + " + 1");
  }

  // ==================== if-then-else ====================

  @Test
  void ifWithNoValueConditionIsNoValue() {
    assertNoValue("if " + NO_BOOL + " then 1 else 2 endif");
  }

  @Test
  void ifWithFalseConditionTakesElseBranch() {
    assertSingleInt(compile("if false then 1 else 2 endif"), 2);
  }

  // ==================== laws that follow ====================

  @Test
  void notOfComparisonWithNoValueIsNoValue() {
    // in the old semantics 'true and []' was false, so 'not (true and [])' held
    assertNoValue("not (true and " + NO_BOOL + ")");
  }

  // ==================== short-circuit soundness (regressions) ====================

  @Test
  void shadowedLetVariableDoesNotLoopTheSkipAnalysis() {
    assertSingleBool(
        compile("let x : Integer = 1 in let x : Integer = x + 1 in false and x > 0"), false);
  }

  @Test
  void letInitializerSeesTheOuterVariableNotALaterSibling() {
    // y = outer x = [], so 'y > 0' is [] and 'false and []' must not be short-circuited to false
    assertNoValue(
        "let x : Integer = "
            + NO_INT
            + " in let y : Integer = x, x : Integer = 1 in false and y > 0");
  }

  @Test
  void arithmeticOnOclAnyElementsIsNotTrustedAsSingle() {
    // y holds a string, so 'y + 1' is [], the body is not [] = [] and forAll is false; skipping
    // the right operand would make the body 'not false' = true
    assertSingleBool(
        compile("Sequence{1}.forAll(x | let y : OclAny = \"a\" in not (false and y + 1 > 0))"),
        false);
  }
}
