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

package tools.vitruv.multimodelocl.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.antlr.v4.runtime.tree.ParseTreeProperty;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.common.ErrorCollector;
import tools.vitruv.multimodelocl.evaluator.EvaluationVisitor;
import tools.vitruv.multimodelocl.evaluator.PrePostMode;
import tools.vitruv.multimodelocl.evaluator.value.OCLElement;
import tools.vitruv.multimodelocl.evaluator.value.Value;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.symboltable.ScopeAnnotator;
import tools.vitruv.multimodelocl.symboltable.SymbolTable;
import tools.vitruv.multimodelocl.symboltable.SymbolTableBuilder;
import tools.vitruv.multimodelocl.symboltable.SymbolTableImpl;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Pass 3 of a compiled constraint, with the standard OCL semantics of {@code pre} and {@code post}:
 * without a pre-state, one run evaluates the invariants and skips {@code pre}/{@code post} blocks;
 * with a pre-state, a run against the post-state models evaluates the invariants and {@code post}
 * blocks, and, if the constraint has {@code pre} blocks, a second run against the pre-state models
 * evaluates them. The type-checked tree is shared: both states are instances of the same metamodel
 * packages.
 */
final class StateRuns {

  /**
   * The runs of one evaluation.
   *
   * @param value the Boolean results of all runs, post-state run first
   * @param postStateRun the run against the (post-state) models given for evaluation
   * @param preStateRun the run against the pre-state models, or {@code null} if there was none
   */
  record Result(Value value, EvaluationVisitor postStateRun, EvaluationVisitor preStateRun) {

    /** The violation records of all runs, post-state run first. */
    List<EvaluationVisitor.ViolationRecord> violations() {
      List<EvaluationVisitor.ViolationRecord> records =
          new ArrayList<>(postStateRun.getViolationRecords());
      if (preStateRun != null) {
        records.addAll(preStateRun.getViolationRecords());
      }
      return records;
    }

    /** The number of context instances all runs evaluated. */
    int evaluatedInstances() {
      return postStateRun.getEvaluatedInstanceCount()
          + (preStateRun != null ? preStateRun.getEvaluatedInstanceCount() : 0);
    }

    /** The outcome of a successful evaluation. */
    EvaluationOutcome outcome() {
      return new EvaluationOutcome(
          false,
          List.of(),
          violations(),
          postStateRun.getSkippedConstraints(),
          evaluatedInstances());
    }
  }

  private StateRuns() {}

  /**
   * Evaluates a compiled constraint.
   *
   * @param tree the type-checked tree
   * @param nodeTypes its node types
   * @param symbolTable the symbol table for the post-state run, built for {@code tree}
   * @param view the (post-state) models
   * @param preState the pre-state, or {@code null} to skip {@code pre}/{@code post} blocks
   * @param instanceOverride optional: per classifier context, the post-state instances to evaluate
   *     instead of the full extension ({@code null} = full extension)
   * @param errors receives the evaluation errors of all runs
   * @return the runs; the pre-state run is skipped if the post-state run reported errors
   */
  static Result evaluate(
      MultiModelOCLParser.ContextDeclCSContext tree,
      ParseTreeProperty<Type> nodeTypes,
      SymbolTable symbolTable,
      ModelAccess view,
      PreState preState,
      Function<MultiModelOCLParser.ClassifierContextCSContext, List<EObject>> instanceOverride,
      ErrorCollector errors) {
    PrePostMode mode = preState == null ? PrePostMode.SKIP : PrePostMode.POST_STATE;
    EvaluationVisitor postStateRun =
        new EvaluationVisitor(symbolTable, view, errors, nodeTypes, mode, preState);
    if (instanceOverride != null) {
      postStateRun.setContextInstanceOverride(instanceOverride);
    }
    Value postValue = postStateRun.visit(tree);
    if (preState == null || errors.hasErrors() || !hasPreconditions(tree)) {
      return new Result(postValue, postStateRun, null);
    }

    ModelAccess preModel = preState.model();
    SymbolTableImpl preSymbolTable = new SymbolTableImpl(preModel);
    new SymbolTableBuilder(preSymbolTable, preModel, errors, new ScopeAnnotator()).visit(tree);
    if (errors.hasErrors()) {
      return new Result(postValue, postStateRun, null);
    }
    EvaluationVisitor preStateRun =
        new EvaluationVisitor(
            preSymbolTable, preModel, errors, nodeTypes, PrePostMode.PRE_STATE, preState);
    Value preValue = preStateRun.visit(tree);
    return new Result(concat(postValue, preValue), postStateRun, preStateRun);
  }

  private static boolean hasPreconditions(MultiModelOCLParser.ContextDeclCSContext tree) {
    for (MultiModelOCLParser.ClassifierContextCSContext context : tree.classifierContextCS()) {
      if (!context.preCS().isEmpty()) {
        return true;
      }
    }
    return false;
  }

  private static Value concat(Value first, Value second) {
    if (first == null) {
      return second;
    }
    if (second == null) {
      return first;
    }
    List<OCLElement> elements = new ArrayList<>(first.getElements());
    elements.addAll(second.getElements());
    return Value.of(elements, Type.bag(Type.BOOLEAN));
  }
}
