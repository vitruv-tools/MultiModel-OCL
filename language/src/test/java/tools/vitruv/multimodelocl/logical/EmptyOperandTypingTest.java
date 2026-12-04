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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.ParseTree;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.DummyTestSpecification;
import tools.vitruv.multimodelocl.MultiModelOCLLexer;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.common.ErrorCollector;
import tools.vitruv.multimodelocl.symboltable.ScopeAnnotator;
import tools.vitruv.multimodelocl.symboltable.SymbolTable;
import tools.vitruv.multimodelocl.symboltable.SymbolTableBuilder;
import tools.vitruv.multimodelocl.symboltable.SymbolTableImpl;
import tools.vitruv.multimodelocl.typechecker.TypeCheckVisitor;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Result types of operators that may receive "no value", following OCL♯ (Fig. 3): a binary operator
 * over single values has type {@code τ^[l₁·l₂, 1]}, i.e. it is optional ({@code ¿τ?}) as soon as
 * one operand is optional; equality is total and stays a single value; {@code if} with an optional
 * condition is optional.
 */
class EmptyOperandTypingTest extends DummyTestSpecification {

  private static final String NO_BOOL = "Sequence{true}.any(b | false)";
  private static final String NO_INT = "Sequence{1}.any(i | false)";

  /** Parses a full expression (the default entry point stops before infix operators). */
  @Override
  protected ParseTree parse(String input) {
    MultiModelOCLLexer lexer = new MultiModelOCLLexer(CharStreams.fromString(input));
    return new MultiModelOCLParser(new CommonTokenStream(lexer)).expCS();
  }

  private Type typeOf(String expression) {
    ParseTree tree = parse(expression);
    ErrorCollector errors = new ErrorCollector();
    var spec = buildDummySpec();
    SymbolTable symbolTable = new SymbolTableImpl(spec);
    ScopeAnnotator scopes = new ScopeAnnotator();
    new SymbolTableBuilder(symbolTable, spec, errors, scopes).visit(tree);
    TypeCheckVisitor typeChecker = new TypeCheckVisitor(symbolTable, spec, errors, scopes);
    Type type = typeChecker.visit(tree);
    assertFalse(
        typeChecker.hasErrors() || errors.hasErrors(),
        () -> "unexpected type error for " + expression + ": " + errors.getErrors());
    return type;
  }

  private void assertOptionalBoolean(String expression) {
    Type type = typeOf(expression);
    assertTrue(type.isOptional(), () -> expression + " should be ¿Boolean? but is " + type);
    assertEquals(Type.BOOLEAN, type.getElementType());
  }

  private void assertSingleBoolean(String expression) {
    Type type = typeOf(expression);
    assertFalse(type.isOptional(), () -> expression + " should be a single value but is " + type);
  }

  @Test
  void andWithOptionalOperandIsOptional() {
    assertOptionalBoolean("true and " + NO_BOOL);
  }

  @Test
  void orWithOptionalOperandIsOptional() {
    assertOptionalBoolean(NO_BOOL + " or false");
  }

  @Test
  void xorWithOptionalOperandIsOptional() {
    assertOptionalBoolean("true xor " + NO_BOOL);
  }

  @Test
  void impliesWithOptionalOperandIsOptional() {
    assertOptionalBoolean("true implies " + NO_BOOL);
  }

  @Test
  void notOfOptionalIsOptional() {
    assertOptionalBoolean("not " + NO_BOOL);
  }

  @Test
  void orderingWithOptionalOperandIsOptional() {
    assertOptionalBoolean(NO_INT + " < 1");
  }

  @Test
  void ifWithOptionalConditionIsOptional() {
    Type type = typeOf("if " + NO_BOOL + " then 1 else 2 endif");
    assertTrue(type.isOptional(), () -> "if with ¿Boolean? condition should be optional: " + type);
  }

  @Test
  void logicalOperatorsOverSingleValuesStaySingle() {
    assertSingleBoolean("true and false");
    assertSingleBoolean("true implies false");
    assertSingleBoolean("not true");
    assertSingleBoolean("1 < 2");
  }

  @Test
  void equalityIsTotalAndStaysSingle() {
    assertSingleBoolean(NO_INT + " == 1");
    assertSingleBoolean(NO_INT + " != " + NO_INT);
  }
}
