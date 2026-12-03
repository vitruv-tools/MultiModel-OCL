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

import java.io.IOException;
import java.nio.file.Path;
import org.antlr.v4.runtime.CharStreams;
import tools.vitruv.multimodelocl.analysis.OclAnalysis;
import tools.vitruv.multimodelocl.analysis.OclAnalyzer;
import tools.vitruv.multimodelocl.common.ErrorCollector;
import tools.vitruv.multimodelocl.evaluator.EvaluationVisitor;
import tools.vitruv.multimodelocl.evaluator.value.Value;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;

/**
 * 3-pass compiler for MultiModelOCL constraints.
 *
 * <p>Executes compilation pipeline:
 *
 * <ol>
 *   <li><b>Pass 1 - Symbol Table Construction</b>: Collects variable declarations and scopes
 *   <li><b>Pass 2 - Type Checking</b>: Validates types and builds nodeTypes mapping
 *   <li><b>Pass 3 - Evaluation</b>: Executes constraint against model instances
 * </ol>
 *
 * <p>Each pass accumulates errors in {@link ErrorCollector}. If any pass encounters errors,
 * subsequent passes are skipped. Supports compilation from strings, files, or paths.
 */
public class MultiModelOCLCompiler {

  /** Metamodel and instance access interface. */
  private final ModelAccess wrapper;

  /** Optional OCL file path (for file-based compilation). */
  private final Path oclFile;

  /** Accumulates errors across all passes. */
  private final ErrorCollector errors = new ErrorCollector();

  /**
   * The pre-state that {@code pre} blocks are evaluated against and {@code @pre}/{@code oclIsNew()}
   * in {@code post} blocks refer to; {@code null} if there is none, then {@code pre}/{@code post}
   * blocks are skipped and reported.
   */
  private final PreState preState;

  /**
   * Last evaluator instance — available after any {@code compile} call for violation introspection.
   *
   * <p>Callers can use {@code getLastEvaluator().getViolatingInstances()} to retrieve the concrete
   * EObjects that violated the constraint, enabling precise per-instance violation messages.
   */
  private EvaluationVisitor lastEvaluator = null;

  /** The runs of the last evaluation, or {@code null} if no evaluation has run yet. */
  private StateRuns.Result lastRuns = null;

  /**
   * Creates compiler with metamodel access and no pre-state — {@code pre}/{@code post} blocks are
   * skipped during evaluation, only {@code inv} is evaluated.
   *
   * @param wrapper Interface to metamodels and instances
   * @param oclFile Optional file path for file-based compilation
   */
  public MultiModelOCLCompiler(ModelAccess wrapper, Path oclFile) {
    this(wrapper, oclFile, null);
  }

  /**
   * Creates compiler with metamodel access and a pre-state — {@code pre} blocks are evaluated
   * against the pre-state models, invariants and {@code post} blocks against {@code wrapper}.
   *
   * @param wrapper Interface to the metamodels and the (post-state) instances
   * @param oclFile Optional file path for file-based compilation
   * @param preState the pre-state, or {@code null} to skip {@code pre}/{@code post} blocks
   */
  public MultiModelOCLCompiler(ModelAccess wrapper, Path oclFile, PreState preState) {
    this.wrapper = wrapper;
    this.oclFile = oclFile;
    this.preState = preState;
  }

  /**
   * Compiles constraint from configured file path.
   *
   * @return Validation result with errors (evaluation results not captured)
   * @throws IOException If file cannot be read
   */
  public ValidationResult compile() throws IOException {
    runPipeline(CharStreams.fromPath(oclFile).toString());
    return new ValidationResult(errors.getErrors(), java.util.List.of());
  }

  /**
   * Compiles and evaluates a constraint given as a string.
   *
   * @param oclSource OCL constraint expression
   * @return Evaluation result, or null if any pass fails
   */
  public Value compile(String oclSource) {
    Value result = runPipeline(oclSource);

    if (errors.hasErrors()) {
      return null;
    }

    return result;
  }

  /**
   * Runs the full 3-pass pipeline on the given input and returns the evaluation result: passes 1
   * and 2 through {@link OclAnalyzer}, whose syntax errors are reported like the passes' errors,
   * pass 3 here.
   *
   * <p>Accumulates errors in {@link #errors}; returns {@code null} if parsing fails or any pass
   * before evaluation reports errors. Sets {@link #lastEvaluator} when evaluation runs.
   *
   * @param source the constraint source
   * @return the evaluation {@link Value}, or {@code null} if a pass before evaluation failed
   */
  private Value runPipeline(String source) {
    // PASSES 1 and 2: symbol table construction and type checking
    OclAnalysis analysis = OclAnalyzer.analyze(source, wrapper, OclAnalyzer.Mode.STRICT);
    analysis.allErrors().forEach(errors::add);
    if (!analysis.compiled()) {
      return null;
    }

    // PASS 3: Evaluation (with a pre-state: a post-state and a pre-state run)
    StateRuns.Result runs =
        StateRuns.evaluate(
            analysis.tree(),
            analysis.nodeTypes(),
            analysis.symbolTable(),
            wrapper,
            preState,
            null,
            errors);
    lastRuns = runs;
    lastEvaluator = runs.postStateRun();
    return runs.value();
  }

  /**
   * Returns whether any compilation errors occurred.
   *
   * @return {@code true} if any compilation errors occurred
   */
  public boolean hasErrors() {
    return errors.hasErrors();
  }

  /**
   * Returns the error collector with all accumulated errors.
   *
   * @return Error collector with all accumulated errors
   */
  public ErrorCollector getErrors() {
    return errors;
  }

  /**
   * Returns the evaluator from the last {@code compile} call.
   *
   * <p>Use {@code getLastEvaluator().getViolatingInstances()} to retrieve the concrete EObjects
   * that violated the constraint, for precise per-instance violation messages.
   *
   * @return The last EvaluationVisitor, or null if no evaluation has run yet
   */
  public EvaluationVisitor getLastEvaluator() {
    return lastEvaluator;
  }

  /** The runs of the last evaluation, or {@code null} if no evaluation has run yet. */
  StateRuns.Result getLastRuns() {
    return lastRuns;
  }
}
