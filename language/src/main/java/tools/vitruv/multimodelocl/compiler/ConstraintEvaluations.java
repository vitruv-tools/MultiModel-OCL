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
import org.eclipse.emf.common.util.Enumerator;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import tools.vitruv.multimodelocl.common.CompileError;
import tools.vitruv.multimodelocl.common.ErrorSeverity;
import tools.vitruv.multimodelocl.evaluator.EvaluationVisitor;
import tools.vitruv.multimodelocl.evaluator.value.Value;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.result.ConstraintResult;
import tools.vitruv.multimodelocl.result.Violation;
import tools.vitruv.multimodelocl.result.Warning;
import tools.vitruv.multimodelocl.source.ConstraintUnit;
import tools.vitruv.multimodelocl.source.OclSourceSplitter;

/**
 * The two halves of evaluating a single constraint text: {@link #evaluateFresh} (compile and
 * evaluate from scratch, exactly as {@code MultiModelOclEngine#evaluate} does) and {@link #render}
 * (turn the raw {@link EvaluationOutcome} into the user-facing {@link ConstraintResult}).
 *
 * <p>Split so that callers that evaluate prepared constraints themselves (the engine's batch path)
 * render their outcomes in exactly the same format.
 */
public final class ConstraintEvaluations {

  /**
   * Stable, greppable prefix identifying a pre/post-skip notice among a {@code ConstraintResult}'s
   * plain-string warnings (the {@code WarningType} itself is not serialized to CLI/JSON output —
   * see {@code MultiModelOclCli}). Consumers (e.g. the VS Code extension) match on this prefix to
   * display skip notices distinctly from constraint violations, and to surface them even when the
   * constraint's invariants all passed (a skipped pre/post is not a violation).
   */
  public static final String PRE_POST_SKIPPED_PREFIX = "PRE/POST SKIPPED:";

  private static final String VIOLATION_SEP = "-".repeat(57);

  private ConstraintEvaluations() {}

  /**
   * Compiles and evaluates {@code constraint} from scratch with a fresh {@link
   * MultiModelOCLCompiler}.
   *
   * @param preState the pre-state for {@code pre}/{@code post} blocks, or {@code null} to skip them
   */
  public static EvaluationOutcome evaluateFresh(
      String constraint, ModelAccess wrapper, PreState preState) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(wrapper, null, preState);
    Value result = compiler.compile(constraint);
    List<CompileError> errors = compiler.hasErrors() ? compiler.getErrors().getErrors() : List.of();

    if (result == null || !errors.isEmpty()) {
      return EvaluationOutcome.failure(errors);
    }

    StateRuns.Result runs = compiler.getLastRuns();
    if (runs == null) {
      return new EvaluationOutcome(false, List.of(), List.of(), List.of(), 0);
    }
    return runs.outcome();
  }

  /**
   * Renders {@code outcome} into the user-facing result: failures become a non-successful result
   * carrying the errors, syntax errors with their positions (a failure without any error becomes a
   * generic syntax error); successes carry one {@code PRE_POST_SKIPPED} warning per skipped block
   * and one {@code CONSTRAINT_VIOLATION} warning per violation record, in record order, headed by
   * the name of the constraint's first block (or "unnamed").
   *
   * <p>Instance labels and source files are computed from the instances' <em>current</em> state,
   * i.e. at render time.
   */
  public static ConstraintResult render(
      String constraint,
      ModelAccess wrapper,
      List<Warning> loaderWarnings,
      EvaluationOutcome outcome) {
    return render(constraint, wrapper, null, loaderWarnings, outcome);
  }

  /**
   * Same as {@link #render(String, ModelAccess, List, EvaluationOutcome)}; a violation of a {@code
   * pre} block names the pre-state model file of its instance.
   *
   * @param preState the pre-state the outcome was evaluated with, or {@code null}
   */
  public static ConstraintResult render(
      String constraint,
      ModelAccess wrapper,
      PreState preState,
      List<Warning> loaderWarnings,
      EvaluationOutcome outcome) {
    if (outcome.failed()) {
      List<CompileError> passErrors = outcome.errors();
      if (passErrors.isEmpty()) {
        passErrors =
            List.of(
                new CompileError(
                    1, 0, "Syntax error in constraint", ErrorSeverity.ERROR, constraint));
      }
      return new ConstraintResult(constraint, false, passErrors, List.of(), loaderWarnings);
    }

    List<Warning> warnings = new ArrayList<>(loaderWarnings);
    for (EvaluationVisitor.SkippedConstraint skipped : outcome.skipped()) {
      warnings.add(new Warning(Warning.WarningType.PRE_POST_SKIPPED, formatSkipNotice(skipped)));
    }

    List<EvaluationVisitor.ViolationRecord> records = outcome.records();
    boolean satisfied = records.isEmpty();
    // read from the tokens only when a violation message needs it
    String constraintName =
        satisfied
            ? null
            : OclSourceSplitter.firstBlock(constraint).map(ConstraintUnit::name).orElse("unnamed");
    List<Violation> violations = new ArrayList<>();
    for (EvaluationVisitor.ViolationRecord violation : records) {
      String filename = sourceFileOf(violation.instance(), wrapper, preState);
      String instanceLabel = describeInstance(violation.instance());
      String message =
          violation.customMessage() != null ? violation.customMessage() : instanceLabel;
      String block =
          formatViolationBlock(
              violation.severity(), constraintName, filename, instanceLabel, message);
      warnings.add(new Warning(Warning.WarningType.CONSTRAINT_VIOLATION, block));
      violations.add(new Violation(violation.severity(), message, violation.instance()));
    }

    return new ConstraintResult(constraint, satisfied, List.of(), List.of(), warnings, violations);
  }

  /** The model file of a violating instance; a pre-state file is marked as such. */
  private static String sourceFileOf(EObject instance, ModelAccess wrapper, PreState preState) {
    String sourceFile = wrapper.getSourceFileForInstance(instance);
    if (sourceFile == null && preState != null) {
      String preFile = preState.model().getSourceFileForInstance(instance);
      sourceFile = preFile != null ? preFile + " (pre-state)" : null;
    }
    return sourceFile != null ? sourceFile : "unknown";
  }

  /** The result reported for every repeated occurrence of a constraint text within one batch. */
  public static ConstraintResult duplicateResult(String constraint) {
    return new ConstraintResult(
        constraint,
        false,
        List.of(),
        List.of(),
        List.of(
            new Warning(
                Warning.WarningType.DUPLICATE_CONSTRAINT, "Constraint specified multiple times")));
  }

  /**
   * A short label of a violating element for the violation message: its class and the first (up to
   * three) set single-valued scalar attributes, e.g. {@code Thing(name="t1", size="5000000000",
   * color="RED")}. Every scalar value counts — strings, booleans, characters, all numbers ({@code
   * EInt}, {@code ELong}, {@code EShort}, {@code EByte}, {@code EFloat}, {@code EDouble}, {@code
   * EBigInteger}, {@code EBigDecimal}) and enum values (by literal name).
   */
  private static String describeInstance(EObject instance) {
    StringBuilder sb = new StringBuilder(instance.eClass().getName()).append("(");
    List<String> parts = new ArrayList<>();
    for (EStructuralFeature feature : instance.eClass().getEAllStructuralFeatures()) {
      if (!feature.isMany()) {
        String value = scalarLabel(instance.eGet(feature));
        if (value != null) {
          parts.add(feature.getName() + "=\"" + value + "\"");
        }
      }
      if (parts.size() >= 3) {
        break;
      }
    }
    sb.append(String.join(", ", parts)).append(")");
    return sb.toString();
  }

  /** The label of a scalar attribute value, or {@code null} for references and unset values. */
  private static String scalarLabel(Object value) {
    if (value instanceof Enumerator enumerator) {
      return enumerator.getName(); // EEnumLiteral (dynamic models) and generated enums alike
    }
    if (value instanceof String
        || value instanceof Number
        || value instanceof Boolean
        || value instanceof Character) {
      return value.toString();
    }
    return null;
  }

  private static String formatViolationBlock(
      String severity, String constraintName, String model, String object, String message) {
    return VIOLATION_SEP
        + "\n"
        + "["
        + severity
        + "] "
        + constraintName
        + "\n"
        + "Model   : "
        + model
        + "\n"
        + "Object  : "
        + object
        + "\n"
        + "Message : "
        + message
        + "\n"
        + VIOLATION_SEP;
  }

  private static String formatSkipNotice(EvaluationVisitor.SkippedConstraint skipped) {
    String label =
        skipped.blockName() != null ? skipped.kind() + " " + skipped.blockName() : skipped.kind();
    return PRE_POST_SKIPPED_PREFIX
        + " '"
        + label
        + "' block in context "
        + skipped.contextName()
        + " was not evaluated — pre/post constraints require a pre-state model, which was not"
        + " given. Only invariants (inv) were checked.";
  }
}
