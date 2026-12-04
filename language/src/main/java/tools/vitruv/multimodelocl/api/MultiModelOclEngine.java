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

package tools.vitruv.multimodelocl.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import tools.vitruv.multimodelocl.adapter.emf.SmartLoader;
import tools.vitruv.multimodelocl.compiler.ConstraintEvaluations;
import tools.vitruv.multimodelocl.compiler.ConstraintListEvaluator;
import tools.vitruv.multimodelocl.compiler.PreparedConstraint;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.result.BatchValidationResult;
import tools.vitruv.multimodelocl.result.ConstraintResult;
import tools.vitruv.multimodelocl.result.FileError;
import tools.vitruv.multimodelocl.result.Warning;

/**
 * Evaluates MultiModelOCL constraints against one model source: a {@link ModelAccess}, or metamodel
 * and instance files.
 *
 * <p>An engine holds no mutable state; configuration methods such as {@link #withThreadPoolSize}
 * return a new engine. Concurrent calls are as safe as the model they evaluate against: an engine
 * over a given {@link ModelAccess} shares it between calls. File-based engines load, for every
 * call, those of their metamodel and instance files that the evaluated constraints need; the set of
 * files is fixed when the engine is created. Relative file paths are resolved against the working
 * directory unless {@link #withModelDirectory} names another directory. The {@code evaluate*}
 * methods report load errors in their results rather than throwing them.
 *
 * <p>{@code pre}/{@code post} blocks have the standard OCL semantics and need a pre-state: the
 * models before the operation, given as a second set of instance files ({@link #forFiles(Path[],
 * Path[], Path[])}) or as a {@link PreState} ({@link #forModel(ModelAccess, PreState)}). {@code
 * pre} blocks are then evaluated against the pre-state, invariants and {@code post} blocks against
 * the (post-state) models. Without a pre-state, {@code pre}/{@code post} blocks are skipped and
 * reported as a warning.
 */
public final class MultiModelOclEngine {

  private static final int DEFAULT_THREAD_POOL_SIZE = Runtime.getRuntime().availableProcessors();

  private final ModelSource source;
  private final int threadPoolSize;

  private MultiModelOclEngine(ModelSource source, int threadPoolSize) {
    this.source = source;
    this.threadPoolSize = threadPoolSize;
  }

  // ------------------------------------------------------------------ creation

  /** An engine that evaluates against {@code model}, without a pre-state. */
  public static MultiModelOclEngine forModel(ModelAccess model) {
    return new MultiModelOclEngine(
        new GivenModel(Objects.requireNonNull(model, "model"), null), DEFAULT_THREAD_POOL_SIZE);
  }

  /**
   * An engine that evaluates against {@code model} as the post-state and {@code preState} as the
   * pre-state of {@code pre}/{@code post} blocks.
   */
  public static MultiModelOclEngine forModel(ModelAccess model, PreState preState) {
    return new MultiModelOclEngine(
        new GivenModel(
            Objects.requireNonNull(model, "model"), Objects.requireNonNull(preState, "preState")),
        DEFAULT_THREAD_POOL_SIZE);
  }

  /**
   * An engine that evaluates against metamodels and instances loaded from files, without a
   * pre-state.
   */
  public static MultiModelOclEngine forFiles(Path[] ecoreFiles, Path[] xmiFiles) {
    return forFiles(ecoreFiles, xmiFiles, new Path[0]);
  }

  /**
   * An engine that evaluates against metamodels and instances loaded from files, with the instances
   * {@code preStateXmiFiles} as the pre-state of {@code pre}/{@code post} blocks. Pre- and
   * post-state objects are matched as {@link
   * tools.vitruv.multimodelocl.adapter.emf.SnapshotPreState} describes.
   *
   * @param preStateXmiFiles the pre-state instance files; empty for no pre-state
   */
  public static MultiModelOclEngine forFiles(
      Path[] ecoreFiles, Path[] xmiFiles, Path[] preStateXmiFiles) {
    return new MultiModelOclEngine(
        new ModelFiles(
            Objects.requireNonNull(ecoreFiles, "ecoreFiles").clone(),
            Objects.requireNonNull(xmiFiles, "xmiFiles").clone(),
            Objects.requireNonNull(preStateXmiFiles, "preStateXmiFiles").clone(),
            null),
        DEFAULT_THREAD_POOL_SIZE);
  }

  /**
   * An engine over the metamodels and instances of a project with the conventional layout ({@code
   * model/src/main/ecore}, {@code model/src/main/instances} and, for the pre-state of {@code
   * pre}/{@code post} blocks, {@code model/src/main/pre-instances}), as listed now; see {@link
   * ConstraintFiles#projectConstraints} for its constraints file.
   *
   * @throws IOException if the project directories cannot be listed
   */
  public static MultiModelOclEngine forProject(Path projectDir) throws IOException {
    Objects.requireNonNull(projectDir, "projectDir");
    return forFiles(
        ConstraintFiles.projectMetamodels(projectDir),
        ConstraintFiles.projectInstances(projectDir),
        ConstraintFiles.projectPreStateInstances(projectDir));
  }

  /**
   * This engine, evaluating constraint lists with {@code threadPoolSize} worker threads (default:
   * the number of available processors).
   *
   * @throws IllegalArgumentException if {@code threadPoolSize} is less than 1
   */
  public MultiModelOclEngine withThreadPoolSize(int threadPoolSize) {
    if (threadPoolSize < 1) {
      throw new IllegalArgumentException("threadPoolSize must be at least 1: " + threadPoolSize);
    }
    return new MultiModelOclEngine(source, threadPoolSize);
  }

  /**
   * This file-based engine, looking up relative metamodel and instance files in {@code
   * modelDirectory} first and in the working directory second. Without a model directory, relative
   * files are resolved against the working directory only.
   *
   * @throws IllegalStateException if this engine does not load files ({@link #forFiles} and {@link
   *     #forProject} engines do)
   */
  public MultiModelOclEngine withModelDirectory(Path modelDirectory) {
    Objects.requireNonNull(modelDirectory, "modelDirectory");
    if (!(source instanceof ModelFiles files)) {
      throw new IllegalStateException("A model directory only applies to file-based engines");
    }
    return new MultiModelOclEngine(
        new ModelFiles(
            files.ecoreFiles(), files.xmiFiles(), files.preStateXmiFiles(), modelDirectory),
        threadPoolSize);
  }

  // ------------------------------------------------------------------ single constraint

  /**
   * Evaluates one constraint; {@code pre}/{@code post} blocks are evaluated if this engine has a
   * pre-state and skipped otherwise.
   */
  public ConstraintResult evaluate(String constraint) {
    Loaded loaded = source.load(List.of(constraint));
    if (loaded.failed()) {
      return loaded.failure(constraint);
    }
    return ConstraintEvaluations.render(
        constraint,
        loaded.model(),
        loaded.preState(),
        loaded.warnings(),
        ConstraintEvaluations.evaluateFresh(constraint, loaded.model(), loaded.preState()));
  }

  // ------------------------------------------------------------------ constraint lists

  /**
   * Evaluates several constraints, in parallel; results are in input order. A constraint that
   * occurs again is reported as a duplicate instead of being evaluated twice.
   */
  public BatchValidationResult evaluateAll(List<String> constraints) {
    if (constraints.isEmpty()) {
      return new BatchValidationResult(List.of());
    }
    Loaded loaded = source.load(constraints);
    if (loaded.failed()) {
      return new BatchValidationResult(constraints.stream().map(loaded::failure).toList());
    }

    int size = constraints.size();
    List<ConstraintResult> results = new ArrayList<>(Collections.nCopies(size, null));
    Set<String> seen = new HashSet<>();
    List<String> distinct = new ArrayList<>();
    List<Integer> distinctIndices = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      String constraint = constraints.get(i);
      if (seen.add(constraint)) {
        distinct.add(constraint);
        distinctIndices.add(i);
      } else {
        results.set(i, ConstraintEvaluations.duplicateResult(constraint));
      }
    }

    PreState preState = loaded.preState();
    List<ConstraintResult> evaluated =
        loaded
            .model()
            .batch(
                view -> {
                  // each constraint is compiled once: its types are prefetched, then evaluated
                  List<PreparedConstraint> prepared =
                      ConstraintListEvaluator.map(
                          distinct, c -> PreparedConstraint.prepare(c, view), threadPoolSize);
                  PreparedConstraint.prefetchInstances(prepared, view);
                  return ConstraintListEvaluator.map(
                      prepared,
                      p ->
                          ConstraintEvaluations.render(
                              p.text(),
                              view,
                              preState,
                              List.of(),
                              p.evaluate(view, preState, null)),
                      threadPoolSize);
                });
    for (int i = 0; i < evaluated.size(); i++) {
      results.set(distinctIndices.get(i), evaluated.get(i));
    }
    return new BatchValidationResult(results);
  }

  /**
   * Evaluates the constraints of an {@code .ocl} file (see {@link ConstraintFiles#read}).
   *
   * @throws IOException if the file cannot be read
   */
  public BatchValidationResult evaluateFile(Path oclFile) throws IOException {
    return evaluateAll(ConstraintFiles.read(oclFile));
  }

  // ------------------------------------------------------------------ model sources

  /** Where the model comes from. */
  private sealed interface ModelSource permits GivenModel, ModelFiles {
    /** The model to evaluate {@code constraints} against. */
    Loaded load(List<String> constraints);
  }

  /** A model access given by the caller, with an optional pre-state. */
  private record GivenModel(ModelAccess model, PreState preState) implements ModelSource {
    @Override
    public Loaded load(List<String> constraints) {
      return new Loaded(model, preState, false, List.of(), List.of());
    }
  }

  /**
   * Metamodel and instance files, loaded per call as far as the constraints need them, and the
   * pre-state instance files (empty for no pre-state); relative paths are looked up in {@code
   * modelDirectory} first, if it is not {@code null}.
   */
  @SuppressWarnings("java:S6218") // arrays are cloned on creation and never exposed
  private record ModelFiles(
      Path[] ecoreFiles, Path[] xmiFiles, Path[] preStateXmiFiles, Path modelDirectory)
      implements ModelSource {
    @Override
    public Loaded load(List<String> constraints) {
      SmartLoader.LoadResult result =
          modelDirectory == null
              ? SmartLoader.loadForConstraints(constraints, ecoreFiles, xmiFiles)
              : SmartLoader.loadForConstraints(constraints, ecoreFiles, xmiFiles, modelDirectory);
      if (result.hasErrors() || preStateXmiFiles.length == 0) {
        return new Loaded(
            result.wrapper, null, result.hasErrors(), result.fileErrors, result.warnings);
      }
      SmartLoader.PreStateLoad pre =
          SmartLoader.loadPreState(result, preStateXmiFiles, modelDirectory);
      List<Warning> warnings = new ArrayList<>(result.warnings);
      warnings.addAll(pre.warnings());
      return new Loaded(
          result.wrapper, pre.preState(), pre.hasErrors(), pre.fileErrors(), warnings);
    }
  }

  /** A loaded model with its optional pre-state, or the errors that prevented loading it. */
  private record Loaded(
      ModelAccess model,
      PreState preState,
      boolean failed,
      List<FileError> fileErrors,
      List<Warning> warnings) {

    /** The result of a constraint that could not be evaluated because loading failed. */
    ConstraintResult failure(String constraint) {
      return new ConstraintResult(constraint, false, List.of(), fileErrors, warnings);
    }
  }
}
