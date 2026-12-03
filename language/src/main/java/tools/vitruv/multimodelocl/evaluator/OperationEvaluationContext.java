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

import org.antlr.v4.runtime.ParserRuleContext;
import tools.vitruv.multimodelocl.evaluator.value.Value;
import tools.vitruv.multimodelocl.symboltable.SymbolTable;

/**
 * What an operation-family evaluator (e.g. {@link StringOperationEvaluation}) needs from {@link
 * EvaluationVisitor}: the receiver value, recursive evaluation of argument expressions and error
 * reporting.
 */
interface OperationEvaluationContext {

  /** Returns the value of the receiver of the operation currently being evaluated. */
  Value receiver();

  /** Evaluates an argument expression. */
  Value evaluate(ParserRuleContext expression);

  /** Evaluates {@code node} with {@code receiver} as the receiver of the operation it denotes. */
  Value evaluateWithReceiver(Value receiver, ParserRuleContext node);

  /**
   * Evaluates the children of {@code node} with {@code receiver} as the receiver of the operation
   * they denote (an operation call delegates to its single alternative).
   */
  Value evaluateChildrenWithReceiver(Value receiver, ParserRuleContext node);

  /** Reports an evaluation error at {@code ctx}. */
  void error(ParserRuleContext ctx, String message);

  /** Returns the static type the type checker recorded for {@code ctx}, or {@code null}. */
  tools.vitruv.multimodelocl.types.Type nodeType(ParserRuleContext ctx);

  /**
   * Whether evaluating {@code expression} may report a runtime error. Lazy operations must then be
   * evaluated strictly, so that skipping elements does not hide errors eager evaluation reports.
   */
  boolean mayReportErrors(ParserRuleContext expression);

  /** Returns the symbol table (iterators bind their variables in fresh local scopes). */
  SymbolTable symbolTable();

  /** Returns the values of the variables (iterators bind their variables to the elements). */
  Environment environment();
}
