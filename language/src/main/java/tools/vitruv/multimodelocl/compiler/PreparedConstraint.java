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

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.antlr.v4.runtime.tree.ParseTreeProperty;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.analysis.OclAnalysis;
import tools.vitruv.multimodelocl.analysis.OclAnalyzer;
import tools.vitruv.multimodelocl.common.CompileError;
import tools.vitruv.multimodelocl.common.ErrorCollector;
import tools.vitruv.multimodelocl.evaluator.AllInstancesTypeScanner;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.symboltable.ScopeAnnotator;
import tools.vitruv.multimodelocl.symboltable.SymbolTableBuilder;
import tools.vitruv.multimodelocl.symboltable.SymbolTableImpl;
import tools.vitruv.multimodelocl.types.Type;

/**
 * A constraint parsed and type-checked once (passes 1 and 2), so that it can be evaluated many
 * times, e.g. by a long-running engine, without lexing, parsing and type checking it again. Each
 * evaluation rebuilds only the symbol table, whose variables hold the values of one evaluation; the
 * parse tree and the node types are read-only and may be shared by concurrent evaluations.
 *
 * <p>A constraint that does not compile keeps the errors of its analysis; every evaluation reports
 * them, exactly like a fresh compile, without compiling again.
 */
public final class PreparedConstraint {

  private static final AtomicLong PREPARATIONS = new AtomicLong();

  private final String text;
  private final MultiModelOCLParser.ContextDeclCSContext tree;
  private final ParseTreeProperty<Type> nodeTypes;

  /**
   * The syntax errors, or the errors and warnings of passes 1 and 2, if the constraint did not
   * compile.
   */
  private final List<CompileError> compileErrors;

  private PreparedConstraint(
      String text,
      MultiModelOCLParser.ContextDeclCSContext tree,
      ParseTreeProperty<Type> nodeTypes,
      List<CompileError> compileErrors) {
    this.text = text;
    this.tree = tree;
    this.nodeTypes = nodeTypes;
    this.compileErrors = compileErrors;
  }

  /**
   * Parses and type-checks {@code text} against {@code wrapper}'s metamodels; never throws for an
   * invalid constraint.
   */
  public static PreparedConstraint prepare(String text, ModelAccess wrapper) {
    PREPARATIONS.incrementAndGet();
    OclAnalysis analysis = OclAnalyzer.analyze(text, wrapper, OclAnalyzer.Mode.STRICT);
    if (!analysis.compiled()) {
      return new PreparedConstraint(text, null, null, analysis.allErrors());
    }
    return new PreparedConstraint(text, analysis.tree(), analysis.nodeTypes(), List.of());
  }

  /** How many constraints were prepared so far in this JVM (for tests and monitoring). */
  public static long preparations() {
    return PREPARATIONS.get();
  }

  /**
   * Requests the instances of every type the {@code constraints} may need in one call, so that a
   * single traversal serves all of them (Wei &amp; Kolovos' "one traversal serves all", across
   * constraints) instead of one traversal per newly requested type. Only an optimization: a failure
   * is ignored, each constraint's evaluation reports it.
   */
  public static void prefetchInstances(
      Collection<PreparedConstraint> constraints, ModelAccess wrapper) {
    try {
      Set<EClass> types = new LinkedHashSet<>();
      for (PreparedConstraint constraint : constraints) {
        types.addAll(constraint.requestedTypes());
      }
      if (types.size() >= 2) {
        wrapper.getAllInstances(types);
      }
    } catch (RuntimeException | StackOverflowError e) {
      // only an optimization: each constraint's own evaluation reports the failure
    }
  }

  /** The constraint text. */
  public String text() {
    return text;
  }

  /** Whether passes 1 and 2 succeeded. */
  public boolean isCompiled() {
    return tree != null;
  }

  /** The parse tree, or {@code null} if the constraint did not compile. */
  public MultiModelOCLParser.ContextDeclCSContext tree() {
    return tree;
  }

  /** The node types of {@link #tree()}, or {@code null} if the constraint did not compile. */
  public ParseTreeProperty<Type> nodeTypes() {
    return nodeTypes;
  }

  /**
   * The metaclasses whose instances evaluating this constraint may request; empty if it did not
   * compile.
   */
  public Set<EClass> requestedTypes() {
    return isCompiled() ? AllInstancesTypeScanner.scan(tree, nodeTypes) : Set.of();
  }

  /**
   * Evaluates the constraint through {@code view}, which must answer for the metamodels it was
   * prepared against.
   *
   * @param preState the pre-state for {@code pre}/{@code post} blocks, or {@code null} to skip them
   * @param instanceOverride optional: per classifier context, the instances to evaluate instead of
   *     the full extension ({@code null} = full extension)
   */
  public EvaluationOutcome evaluate(
      ModelAccess view,
      PreState preState,
      Function<MultiModelOCLParser.ClassifierContextCSContext, List<EObject>> instanceOverride) {
    if (!isCompiled()) {
      return EvaluationOutcome.failure(compileErrors);
    }
    ErrorCollector errors = new ErrorCollector();
    SymbolTableImpl symbolTable = new SymbolTableImpl(view);
    new SymbolTableBuilder(symbolTable, view, errors, new ScopeAnnotator()).visit(tree);
    if (errors.hasErrors()) {
      return EvaluationOutcome.failure(errors.getErrors());
    }
    StateRuns.Result runs =
        StateRuns.evaluate(tree, nodeTypes, symbolTable, view, preState, instanceOverride, errors);
    if (errors.hasErrors()) {
      return EvaluationOutcome.failure(errors.getErrors());
    }
    return runs.outcome();
  }
}
