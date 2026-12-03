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

package tools.vitruv.multimodelocl.adapter.emf;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.result.ConstraintResult;
import tools.vitruv.multimodelocl.result.Warning;

/**
 * Matching two model snapshots ({@link SnapshotPreState}), observed through {@code pre}/{@code
 * post} constraints evaluated with a pre-state given as files: resources match by file name or, as
 * leftovers, by being the only one of their package; objects match by URI fragment.
 */
class SnapshotPreStateTest {

  private static final Path ECORE =
      Path.of("src/test/resources/test-metamodels/spaceMission.ecore").toAbsolutePath();
  private static final String HEADER =
      "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
          + "<spaceMission:Spacecraft xmi:version=\"2.0\" xmlns:xmi=\"http://www.omg.org/XMI\""
          + " xmlns:spaceMission=\"http://www.example.org/spaceMission\"";

  @TempDir Path dir;
  private Path post;
  private Path pre;

  @BeforeEach
  void writeSnapshots() throws IOException {
    post = Files.createDirectories(dir.resolve("post"));
    pre = Files.createDirectories(dir.resolve("pre"));
    // between the snapshots the mass grew and a payload was added at the end
    write(post, "discovery.spacemission", "Discovery", 1300, "Camera", "Antenna", "Radar");
    write(pre, "discovery.spacemission", "Discovery", 1200, "Camera", "Antenna");
  }

  private static Path write(Path folder, String file, String name, int mass, String... payloads)
      throws IOException {
    StringBuilder xml = new StringBuilder(HEADER);
    xml.append(" name=\"")
        .append(name)
        .append("\" serialNumber=\"SC\" mass=\"")
        .append(mass)
        .append("\" operational=\"true\">\n");
    for (String payload : payloads) {
      xml.append("  <payloads name=\"").append(payload).append("\" type=\"t\"/>\n");
    }
    xml.append("</spaceMission:Spacecraft>\n");
    return Files.writeString(folder.resolve(file), xml.toString());
  }

  private ConstraintResult eval(Path[] xmi, Path[] preXmi, String constraint) {
    ConstraintResult result =
        MultiModelOclEngine.forFiles(new Path[] {ECORE}, xmi, preXmi).evaluate(constraint);
    assertThat(result.isSuccess()).as(result.toDetailedErrorString()).isTrue();
    assertThat(result.getWarnings())
        .extracting(Warning::getType)
        .as(result.toDetailedErrorString())
        .doesNotContain(Warning.WarningType.PRE_POST_SKIPPED);
    return result;
  }

  private ConstraintResult eval(String constraint) {
    return eval(
        new Path[] {post.resolve("discovery.spacemission")},
        new Path[] {pre.resolve("discovery.spacemission")},
        constraint);
  }

  @Test
  void atPreReadsTheMatchedPreStateObject() {
    ConstraintResult result =
        eval(
            "context spaceMission::Spacecraft::grow() post:"
                + " self.mass@pre == 1200 and self.mass == 1300 and self.payloads@pre.size() == 2");

    assertThat(result.isSatisfied()).as(result.toDetailedErrorString()).isTrue();
  }

  @Test
  void anUnmatchedPostStateObjectIsNew() {
    ConstraintResult result =
        eval("context spaceMission::Payload::add() post: not self.oclIsNew()");

    assertThat(result.getViolations()).hasSize(1);
    assertThat(result.getViolations().get(0).instance().eGet(nameOf(result))).isEqualTo("Radar");
  }

  @Test
  void preBlocksAreEvaluatedAgainstThePreState() {
    ConstraintResult result =
        eval(
            """
            context spaceMission::Spacecraft::grow()
            pre two: self.payloads.size() == 2
            pre three: self.payloads.size() == 3
            """);

    assertThat(result.getViolations()).hasSize(1);
    assertThat(result.getViolations().get(0).instance().eGet(massOf(result))).isEqualTo(1200);
  }

  @Test
  void invariantsAreOnlyEvaluatedOnThePostState() {
    ConstraintResult result = eval("context spaceMission::Spacecraft inv: self.mass > 1250");

    assertThat(result.isSatisfied()).as(result.toDetailedErrorString()).isTrue();
  }

  @Test
  void differentlyNamedResourcesMatchIfTheyAreTheOnlyOnesOfTheirPackage() throws IOException {
    Path renamed = write(pre, "old-discovery.spacemission", "Discovery", 1200, "Camera");

    ConstraintResult result =
        eval(
            new Path[] {post.resolve("discovery.spacemission")},
            new Path[] {renamed},
            "context spaceMission::Spacecraft::grow() post: self.mass@pre == 1200");

    assertThat(result.isSatisfied()).as(result.toDetailedErrorString()).isTrue();
  }

  @Test
  void ambiguousLeftoverResourcesDoNotMatch() throws IOException {
    Path otherPost = write(post, "voyager.spacemission", "Voyager", 700);
    Path firstPre = write(pre, "a.spacemission", "Discovery", 1200);
    Path secondPre = write(pre, "b.spacemission", "Voyager", 700);

    ConstraintResult result =
        eval(
            new Path[] {post.resolve("discovery.spacemission"), otherPost},
            new Path[] {firstPre, secondPre},
            "context spaceMission::Spacecraft::grow() post: self.oclIsNew()");

    assertThat(result.isSatisfied()).as(result.toDetailedErrorString()).isTrue();
  }

  private static org.eclipse.emf.ecore.EStructuralFeature nameOf(ConstraintResult result) {
    return result.getViolations().get(0).instance().eClass().getEStructuralFeature("name");
  }

  private static org.eclipse.emf.ecore.EStructuralFeature massOf(ConstraintResult result) {
    return result.getViolations().get(0).instance().eClass().getEStructuralFeature("mass");
  }
}
