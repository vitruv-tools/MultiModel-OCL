/*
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
 */

import java.nio.file.Path;
import java.util.List;
import tools.vitruv.multimodelocl.api.ConstraintFiles;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.result.BatchValidationResult;
import tools.vitruv.multimodelocl.result.ConstraintResult;

/**
 * Demonstrates the Java API of MultiModelOCL ({@link MultiModelOclEngine}) on this example project.
 *
 * <p>Run it from this folder with the CLI jar on the class path:
 *
 * <pre>
 * java -cp multimodelocl-language-*-cli.jar Main.java
 * </pre>
 *
 * <p>The project has the conventional layout:
 *
 * <pre>
 * model/src/main/
 *   constraints.ocl   - the constraints
 *   ecore/            - spaceMission.ecore, satelliteSystem.ecore
 *   instances/        - spacecraft-*.spacemission, satellite-*.satellitesystem
 *   pre-instances/    - optional: the pre-state of pre/post blocks
 * </pre>
 */
public class Main {

  private static final Path PROJECT = Path.of(".");
  private static final Path MODEL_DIR = Path.of("model", "src", "main");

  private static final Path[] METAMODELS = {
    Path.of("ecore/spaceMission.ecore"), Path.of("ecore/satelliteSystem.ecore")
  };

  /**
   * Runs the three demos: project evaluation, explicit files and a constraint list.
   *
   * @param args unused
   * @throws Exception if a demo fails to load its models
   */
  public static void main(String[] args) throws Exception {
    demoProjectEvaluation();
    demoExplicitFiles();
    demoConstraintList();
    demoSingleConstraint();
    demoPrePost();
  }

  /** All constraints of the project, with metamodels and models found by convention. */
  private static void demoProjectEvaluation() throws Exception {
    printSection("1. Project evaluation");
    BatchValidationResult result =
        MultiModelOclEngine.forProject(PROJECT)
            .evaluateFile(ConstraintFiles.projectConstraints(PROJECT));
    System.out.println(result.getSummary());
    System.out.println("  Satisfied: " + result.getSatisfiedConstraints().size());
    System.out.println("  Violated:  " + result.getViolatedConstraints().size());
    System.out.println("  Failed:    " + result.getFailedConstraints().size());
  }

  /** The constraints file against chosen model files. */
  private static void demoExplicitFiles() throws Exception {
    printSection("2. Explicit files");
    Path[] instances = {
      Path.of("instances/spacecraft-voyager.spacemission"),
      Path.of("instances/satellite-voyager.satellitesystem"),
      Path.of("instances/satellite-hubble.satellitesystem")
    };
    BatchValidationResult result =
        MultiModelOclEngine.forFiles(METAMODELS, instances)
            .withModelDirectory(MODEL_DIR)
            .evaluateFile(MODEL_DIR.resolve("constraints.ocl"));
    System.out.println(result.getSummary());
  }

  /** Constraints given as strings. */
  private static void demoConstraintList() {
    printSection("3. Constraint list");
    List<String> constraints =
        List.of(
            "context spaceMission::Spacecraft inv positiveMass: self.mass > 0",
            "context spaceMission::Spacecraft inv operational: self.operational");
    BatchValidationResult result = voyager().evaluateAll(constraints);
    System.out.println(result.getDetailedReport());
  }

  /** One cross-metamodel constraint. */
  private static void demoSingleConstraint() {
    printSection("4. Single cross-metamodel constraint");
    ConstraintResult result =
        voyager()
            .evaluate(
                """
                context spaceMission::Spacecraft inv serialNumberMatch:
                  satelliteSystem::Satellite.allInstances().exists(sat |
                    sat.serialNumber == self.serialNumber)
                """);
    System.out.println("Success:   " + result.isSuccess());
    System.out.println("Satisfied: " + result.isSatisfied());
  }

  /**
   * Pre- and postconditions of an operation, evaluated on two snapshots of the models. Here both
   * snapshots are the same file, so the mass is unchanged and no payload is new.
   */
  private static void demoPrePost() {
    printSection("5. Pre- and postconditions");
    Path[] models = {Path.of("instances/spacecraft-with-payloads.spacemission")};
    ConstraintResult result =
        MultiModelOclEngine.forFiles(METAMODELS, models, models)
            .withModelDirectory(MODEL_DIR)
            .evaluate(
                """
                context spaceMission::Spacecraft::launch()
                  pre ready: self.operational
                  post massKept: self.mass == self.mass@pre
                  post noNewPayloads: self.payloads.forAll(p | not p.oclIsNew())
                """);
    System.out.println("Satisfied: " + result.isSatisfied());
  }

  private static MultiModelOclEngine voyager() {
    Path[] instances = {
      Path.of("instances/spacecraft-voyager.spacemission"),
      Path.of("instances/satellite-voyager.satellitesystem")
    };
    return MultiModelOclEngine.forFiles(METAMODELS, instances).withModelDirectory(MODEL_DIR);
  }

  private static void printSection(String title) {
    System.out.println();
    System.out.println("=== " + title + " ===");
  }
}
