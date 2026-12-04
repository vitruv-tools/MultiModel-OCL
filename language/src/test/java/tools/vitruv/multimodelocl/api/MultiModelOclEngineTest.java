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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.vitruv.multimodelocl.TestModels;
import tools.vitruv.multimodelocl.adapter.emf.SmartLoader;
import tools.vitruv.multimodelocl.compiler.ConstraintEvaluations;
import tools.vitruv.multimodelocl.result.BatchValidationResult;
import tools.vitruv.multimodelocl.result.ConstraintResult;
import tools.vitruv.multimodelocl.result.Warning;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;
import tools.vitruv.multimodelocl.testsupport.LiveModel;

/**
 * The instance API. Before the static facade was switched to delegate to it, the engine was checked
 * to return the same results as the facade's own implementation; these tests pin the observable
 * outcomes instead, so that they outlive the facade.
 */
class MultiModelOclEngineTest {

  private static final Path SPACE_MISSION_ECORE =
      Path.of("src/test/resources/test-metamodels/spaceMission.ecore");
  private static final Path[] ECORE = {SPACE_MISSION_ECORE};
  private static final Path[] XMI = {
    Path.of("spacecraft-atlas.spacemission"), Path.of("spacecraft-heavy.spacemission")
  };
  private static final Path[] MISSING_XMI = {Path.of("does-not-exist.spacemission")};
  private static final Path PROJECT = Path.of("src/test/resources/test-project");

  private static final String SATISFIED = "context spaceMission::Spacecraft inv: self.mass >= 0";
  private static final String VIOLATED = "context spaceMission::Spacecraft inv: self.mass < 0";
  private static final String COMPILE_ERROR =
      "context spaceMission::Spacecraft inv: self.noSuchFeature > 0";
  private static final String PRE_BLOCK =
      "context spaceMission::Spacecraft::launch() pre massPositive: self.mass >= 0";
  private static final String EDGE_CONSTRAINT = "context edge::Item inv: self.value >= 0";

  @TempDir Path dir;

  private static MultiModelOclEngine files() {
    return MultiModelOclEngine.forFiles(ECORE, XMI).withModelDirectory(TestModels.DIRECTORY);
  }

  /** The same models, with themselves as the pre-state (an operation that changed nothing). */
  private static MultiModelOclEngine filesWithPreState() {
    return MultiModelOclEngine.forFiles(ECORE, XMI, XMI).withModelDirectory(TestModels.DIRECTORY);
  }

  // ------------------------------------------------------------------ single constraints

  @Test
  void evaluatesSatisfiedViolatedAndInvalidConstraints() {
    ConstraintResult satisfied = files().evaluate(SATISFIED);
    ConstraintResult violated = files().evaluate(VIOLATED);
    ConstraintResult invalid = files().evaluate(COMPILE_ERROR);

    assertThat(satisfied.isSuccess()).isTrue();
    assertThat(satisfied.isSatisfied()).isTrue();
    assertThat(violated.isSuccess()).isTrue();
    assertThat(violated.getViolations())
        .isNotEmpty()
        .allSatisfy(v -> assertThat(v.instance().eClass().getName()).isEqualTo("Spacecraft"));
    assertThat(invalid.isSuccess()).isFalse();
    assertThat(invalid.getCompilerErrors()).isNotEmpty();
  }

  @Test
  void skipsPrePostBlocksWithoutAPreState() {
    assertThat(warningMessages(files().evaluate(PRE_BLOCK))).anyMatch(SatisfiesSkip::isSkip);
    ConstraintResult withPreState = filesWithPreState().evaluate(PRE_BLOCK);
    assertThat(warningMessages(withPreState)).noneMatch(SatisfiesSkip::isSkip);
    assertThat(withPreState.isSatisfied()).as(describe(withPreState)).isTrue();
  }

  /**
   * The Ecore metamodel is built in: a constraint referring to {@code ecore::} needs no {@code
   * .ecore} file for it, and the other constraints of the file are not affected.
   */
  @Test
  void ecoreNeedsNoMetamodelFile() {
    ConstraintResult result =
        files()
            .evaluate(
                "context spaceMission::Spacecraft inv: self.oclIsKindOf(ecore::EObject)"
                    + " and ecore::EClass.allInstances().exists(c | c.name == \"Spacecraft\")");

    assertThat(result.getFileErrors()).isEmpty();
    assertThat(result.isSuccess()).as(result.toDetailedErrorString()).isTrue();
    assertThat(result.isSatisfied()).isTrue();
  }

  @Test
  void reportsLoadErrorsInTheResult() {
    ConstraintResult result = MultiModelOclEngine.forFiles(ECORE, MISSING_XMI).evaluate(SATISFIED);

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getFileErrors()).isNotEmpty();
  }

  @Test
  void evaluatesAgainstAGivenModel() {
    SmartLoader.LoadResult load =
        SmartLoader.loadForConstraint(VIOLATED, ECORE, XMI, TestModels.DIRECTORY);

    assertThat(describe(MultiModelOclEngine.forModel(load.wrapper).evaluate(VIOLATED)))
        .isEqualTo(describe(files().evaluate(VIOLATED)));
  }

  @Test
  void evaluatesAgainstAnInMemoryModel() {
    LiveModel live = EdgeFixture.create().model();

    ConstraintResult result = MultiModelOclEngine.forModel(live).evaluate(EDGE_CONSTRAINT);

    assertThat(result.isSuccess()).as(result.toDetailedErrorString()).isTrue();
  }

  // ------------------------------------------------------------------ constraint lists

  @Test
  void evaluateAllKeepsOrderAndReportsDuplicates() {
    List<String> constraints =
        List.of(VIOLATED, SATISFIED, COMPILE_ERROR, SATISFIED, PRE_BLOCK, VIOLATED);

    List<ConstraintResult> results =
        files().withThreadPoolSize(3).evaluateAll(constraints).getResults();

    assertThat(results).extracting(ConstraintResult::getConstraint).isEqualTo(constraints);
    for (int i : new int[] {0, 1, 2, 4}) {
      assertThat(describe(results.get(i)))
          .as("same as a single evaluation: %s", constraints.get(i))
          .isEqualTo(describe(files().evaluate(constraints.get(i))));
    }
    for (int i : new int[] {3, 5}) {
      assertThat(results.get(i).getWarnings())
          .extracting(Warning::getType)
          .containsExactly(Warning.WarningType.DUPLICATE_CONSTRAINT);
    }
  }

  @Test
  void evaluateAllWithAPreStateEvaluatesPrePostBlocks() {
    List<String> constraints = List.of(SATISFIED, PRE_BLOCK);

    assertThat(warningMessages(files().evaluateAll(constraints).getResults().get(1)))
        .anyMatch(SatisfiesSkip::isSkip);
    assertThat(warningMessages(filesWithPreState().evaluateAll(constraints).getResults().get(1)))
        .noneMatch(SatisfiesSkip::isSkip);
  }

  @Test
  void evaluateAllReportsLoadErrorsForEveryConstraint() {
    List<ConstraintResult> results =
        MultiModelOclEngine.forFiles(ECORE, MISSING_XMI)
            .evaluateAll(List.of(SATISFIED, VIOLATED))
            .getResults();

    assertThat(results).hasSize(2).allSatisfy(r -> assertThat(r.getFileErrors()).isNotEmpty());
  }

  @Test
  void evaluateAllOfNothingIsEmpty() {
    assertThat(files().evaluateAll(List.of()).getResults()).isEmpty();
  }

  @Test
  void evaluateFileEvaluatesEveryBlockAsAUnit() throws IOException {
    Path oclFile = writeConstraintsFile();

    BatchValidationResult result = files().evaluateFile(oclFile);
    BatchValidationResult withPreState = filesWithPreState().evaluateFile(oclFile);

    assertThat(result.getResults()).hasSize(3);
    assertThat(result.getResults().get(0).isSatisfied()).isTrue();
    assertThat(result.getResults().get(1).getViolations()).isNotEmpty();
    assertThat(warningMessages(result.getResults().get(2))).anyMatch(SatisfiesSkip::isSkip);
    assertThat(warningMessages(withPreState.getResults().get(2))).noneMatch(SatisfiesSkip::isSkip);
  }

  @Test
  void violationMessagesAreHeadedByTheConstraintName() {
    ConstraintResult named =
        files().evaluate("context spaceMission::Spacecraft inv heavy: self.mass < 0");
    ConstraintResult unnamed = files().evaluate(VIOLATED);

    assertThat(warningMessages(named)).isNotEmpty().allMatch(m -> m.contains("] heavy\n"));
    assertThat(warningMessages(unnamed)).isNotEmpty().allMatch(m -> m.contains("] unnamed\n"));
  }

  @Test
  void evaluateFileKeepsCommentsAndKeywordsInsideTheirConstraint() throws IOException {
    // each of these used to break the regex-based split: a trailing comment ended up as an
    // operator at the end of the unit, keywords inside a string or comment started a new unit
    Path oclFile =
        Files.writeString(
            dir.resolve("constraints.ocl"),
            """
            context spaceMission::Spacecraft
              inv trailing: self.mass >= 0 -- context spaceMission::Mission
              inv quoted: self.name != "inv b: context x"
              inv atEnd: self.mass >= 0 -- the end\
            """);

    BatchValidationResult result = files().evaluateFile(oclFile);

    assertThat(result.getResults())
        .extracting(ConstraintResult::getConstraint)
        .containsExactly(
            "context spaceMission::Spacecraft\ninv trailing: self.mass >= 0",
            "context spaceMission::Spacecraft\ninv quoted: self.name != \"inv b: context x\"",
            "context spaceMission::Spacecraft\ninv atEnd: self.mass >= 0");
    assertThat(result.getResults())
        .allSatisfy(r -> assertThat(r.isSuccess()).as(describe(r)).isTrue())
        .allSatisfy(r -> assertThat(r.isSatisfied()).as(describe(r)).isTrue());
  }

  @Test
  void missingConstraintsFileThrows() {
    assertThatThrownBy(() -> files().evaluateFile(dir.resolve("missing.ocl")))
        .isInstanceOf(IOException.class);
  }

  @Test
  void evaluatesAProject() throws IOException {
    Path constraints = ConstraintFiles.projectConstraints(PROJECT);

    BatchValidationResult result =
        MultiModelOclEngine.forProject(PROJECT).evaluateFile(constraints);

    assertThat(result.getResults()).hasSize(ConstraintFiles.read(constraints).size());
    assertThat(result.allSucceeded()).isTrue();
    assertThat(result.getSatisfiedConstraints()).isNotEmpty();
  }

  @Test
  void aProjectWithoutMetamodelsCannotBeEvaluated() throws IOException {
    ConstraintResult result = MultiModelOclEngine.forProject(dir).evaluate(SATISFIED);

    assertThat(result.isSuccess()).isFalse();
  }

  // ------------------------------------------------------------------ engine properties

  @Test
  void withThreadPoolSizeReturnsANewEngineAndKeepsTheOriginal() {
    MultiModelOclEngine engine = files();
    MultiModelOclEngine single = engine.withThreadPoolSize(1);

    assertThat(single).isNotSameAs(engine);
    assertThat(describe(single.evaluateAll(List.of(SATISFIED, VIOLATED))))
        .isEqualTo(describe(engine.evaluateAll(List.of(SATISFIED, VIOLATED))));
  }

  @Test
  void threadPoolSizeMustBePositive() {
    MultiModelOclEngine engine = files();
    assertThatThrownBy(() -> engine.withThreadPoolSize(0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void filePathArraysAreCopied() {
    Path[] ecore = ECORE.clone();
    Path[] xmi = XMI.clone();
    MultiModelOclEngine engine =
        MultiModelOclEngine.forFiles(ecore, xmi).withModelDirectory(TestModels.DIRECTORY);
    ecore[0] = dir.resolve("missing.ecore");
    xmi[0] = MISSING_XMI[0];

    assertThat(engine.evaluate(SATISFIED).getFileErrors()).isEmpty();
  }

  @Test
  void rejectsNullArguments() {
    assertThatThrownBy(() -> MultiModelOclEngine.forModel(null))
        .isInstanceOf(NullPointerException.class);
    var model = EdgeFixture.create().model();
    assertThatThrownBy(() -> MultiModelOclEngine.forModel(model, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> MultiModelOclEngine.forFiles(null, XMI))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> MultiModelOclEngine.forProject(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> MultiModelOclEngine.forFiles(ECORE, XMI, null))
        .isInstanceOf(NullPointerException.class);
  }

  // ------------------------------------------------------------------ model directory

  @Test
  void relativeFilesAreResolvedAgainstTheModelDirectory() {
    MultiModelOclEngine engine =
        MultiModelOclEngine.forFiles(ECORE, XMI).withModelDirectory(TestModels.DIRECTORY);

    assertThat(engine.evaluate(SATISFIED).getFileErrors()).isEmpty();
  }

  @Test
  void withoutAModelDirectoryRelativeFilesAreResolvedAgainstTheWorkingDirectory() {
    Path[] relativeToWorkingDirectory = {TestModels.DIRECTORY.resolve(XMI[0])};

    assertThat(MultiModelOclEngine.forFiles(ECORE, XMI).evaluate(SATISFIED).getFileErrors())
        .isNotEmpty();
    assertThat(
            MultiModelOclEngine.forFiles(ECORE, relativeToWorkingDirectory)
                .evaluate(SATISFIED)
                .getFileErrors())
        .isEmpty();
  }

  @Test
  void aFileMissingInTheModelDirectoryIsLookedUpInTheWorkingDirectory() {
    Path[] relativeToWorkingDirectory = {TestModels.DIRECTORY.resolve(XMI[0])};
    MultiModelOclEngine engine =
        MultiModelOclEngine.forFiles(ECORE, relativeToWorkingDirectory).withModelDirectory(dir);

    assertThat(engine.evaluate(SATISFIED).getFileErrors()).isEmpty();
  }

  @Test
  void theModelDirectoryWinsOverTheWorkingDirectory() throws IOException {
    // the same relative path names Atlas in the working directory and Voyager in the model
    // directory
    Path relative = TestModels.DIRECTORY.resolve(XMI[0]);
    Path shadow = dir.resolve(relative);
    Files.createDirectories(shadow.getParent());
    Files.copy(TestModels.DIRECTORY.resolve("spacecraft-voyager.spacemission"), shadow);
    Path[] relativeFiles = {relative};
    String isAtlas = "context spaceMission::Spacecraft inv: self.name == \"Atlas\"";

    MultiModelOclEngine fromWorkingDirectory = MultiModelOclEngine.forFiles(ECORE, relativeFiles);
    MultiModelOclEngine fromModelDirectory = fromWorkingDirectory.withModelDirectory(dir);

    assertThat(fromWorkingDirectory.evaluate(isAtlas).isSatisfied()).isTrue();
    assertThat(fromModelDirectory.evaluate(isAtlas).getViolations()).isNotEmpty();
  }

  @Test
  void withModelDirectoryReturnsANewEngine() {
    MultiModelOclEngine engine = MultiModelOclEngine.forFiles(ECORE, XMI);

    assertThat(engine.withModelDirectory(TestModels.DIRECTORY)).isNotSameAs(engine);
    assertThat(engine.evaluate(SATISFIED).getFileErrors()).isNotEmpty();
  }

  @Test
  void aModelDirectoryOnlyAppliesToFileBasedEngines() {
    LiveModel live = EdgeFixture.create().model();
    MultiModelOclEngine engine = MultiModelOclEngine.forModel(live.wrapper());

    assertThatThrownBy(() -> engine.withModelDirectory(TestModels.DIRECTORY))
        .isInstanceOf(IllegalStateException.class);
    MultiModelOclEngine fresh = files();
    assertThatThrownBy(() -> fresh.withModelDirectory(null))
        .isInstanceOf(NullPointerException.class);
  }

  // ------------------------------------------------------------------ ConstraintFiles

  @Test
  void constraintFilesSplitsContextBlocksIntoUnits() throws IOException {
    Path oclFile =
        Files.writeString(
            dir.resolve("units.ocl"),
            """
            import spaceMission : 'spaceMission.ecore'
            -- comment
            context spaceMission::Spacecraft
              inv a: self.mass >= 0
              pre b: self.mass@pre >= 0
            context spaceMission::Mission inv c: true
            """);

    assertThat(ConstraintFiles.read(oclFile))
        .containsExactly(
            "context spaceMission::Spacecraft\ninv a: self.mass >= 0",
            "context spaceMission::Spacecraft\npre b: self.mass@pre >= 0",
            "context spaceMission::Mission\ninv c: true");
  }

  @Test
  void projectConstraintsFollowTheProjectLayout() {
    assertThat(ConstraintFiles.projectConstraints(PROJECT))
        .isEqualTo(PROJECT.resolve("model/src/main/constraints.ocl"));
  }

  // ------------------------------------------------------------------ helpers

  /** Whether a warning is the notice that a pre/post block was skipped. */
  private static final class SatisfiesSkip {
    static boolean isSkip(String message) {
      return message.startsWith(ConstraintEvaluations.PRE_POST_SKIPPED_PREFIX);
    }
  }

  private Path writeConstraintsFile() throws IOException {
    return Files.writeString(
        dir.resolve("constraints.ocl"),
        """
        -- a comment
        import spaceMission : 'spaceMission.ecore'
        context spaceMission::Spacecraft
          inv nonNegative: self.mass >= 0
          inv negative: self.mass < 0
        context spaceMission::Spacecraft::launch()
          pre massPositive: self.mass >= 0
        """);
  }

  private static List<String> warningMessages(ConstraintResult result) {
    return result.getWarnings().stream().map(Warning::getMessage).toList();
  }

  private static String describe(BatchValidationResult result) {
    return result.getResults().stream()
        .map(MultiModelOclEngineTest::describe)
        .collect(Collectors.joining("\n---\n"));
  }

  /** Everything a caller can observe, with object identities (hash codes) masked. */
  private static String describe(ConstraintResult result) {
    String text =
        String.join(
            "\n",
            "constraint=" + result.getConstraint(),
            "success=" + result.isSuccess(),
            "satisfied=" + result.isSatisfied(),
            "errors="
                + result.getCompilerErrors().stream()
                    .map(e -> e.getLine() + ":" + e.getColumn() + " " + e.getMessage())
                    .toList(),
            "fileErrors=" + result.getFileErrors(),
            "warnings=" + result.getWarnings(),
            "violations="
                + result.getViolations().stream()
                    .map(
                        v ->
                            v.severity()
                                + " "
                                + v.message()
                                + " "
                                + v.instance().eClass().getName())
                    .toList());
    return text.replaceAll("@[0-9a-f]{4,}", "@#");
  }
}
