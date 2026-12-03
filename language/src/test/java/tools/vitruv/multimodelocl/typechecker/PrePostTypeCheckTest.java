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

package tools.vitruv.multimodelocl.typechecker;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.eclipse.emf.ecore.EPackage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.TestModels;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.result.ConstraintResult;

/**
 * M2 (type-checking) tests for the standard OCL rules of {@code pre}/{@code post} blocks: they
 * belong to operation contexts, invariants to classifier contexts; {@code @pre}, {@code result} and
 * {@code oclIsNew()} are only valid in {@code post} blocks.
 *
 * <p>Uses the brakesystem metamodel so context types resolve and property type-checking is
 * exercised. {@code BrakeDisk} has {@code diameterInMM}/{@code minimumThicknessInMM} (Integer),
 * {@code ventilated} (Boolean), and (inherited) {@code id} (String). Without a pre-state model the
 * blocks are skipped at evaluation, so a successful result here means "type-checks".
 */
class PrePostTypeCheckTest {

  private static final Path BRAKESYSTEM_ECORE =
      Path.of("src/test/resources/test-metamodels/brakesystem.ecore");
  private static final Path BRAKESYSTEM_INSTANCE = Path.of("brakesystem.brakesystem");
  private static final String OP = "context brakesystem::BrakeDisk::inspect()";

  @AfterAll
  static void cleanupRegistry() {
    EPackage.Registry.INSTANCE.remove("http://vitruv.tools/brakesystem/model");
  }

  private static ConstraintResult eval(String constraint) {
    return MultiModelOclEngine.forFiles(
            new Path[] {BRAKESYSTEM_ECORE}, new Path[] {BRAKESYSTEM_INSTANCE})
        .withModelDirectory(TestModels.DIRECTORY)
        .evaluate(constraint);
  }

  private static void assertAccepted(String constraint) {
    ConstraintResult result = eval(constraint);
    assertTrue(result.isSuccess(), () -> "Expected success: " + result.toDetailedErrorString());
  }

  private static void assertRejected(String constraint, String messagePart) {
    ConstraintResult result = eval(constraint);
    assertFalse(result.isSuccess(), () -> "Expected failure for: " + constraint);
    assertTrue(
        result.getCompilerErrors().stream().anyMatch(e -> e.getMessage().contains(messagePart)),
        () -> "Error should mention '" + messagePart + "': " + result.toDetailedErrorString());
  }

  // ==================== Block kinds and contexts ====================

  @Test
  void preAndPostInAnOperationContextAreAccepted() {
    assertAccepted(OP + " pre: self.diameterInMM > 0 post: self.diameterInMM > 0");
  }

  @Test
  void severalPreAndPostBlocksAreAccepted() {
    assertAccepted(
        OP
            + """

            pre p1: self.diameterInMM > 0
            pre p2: self.diameterInMM > 1
            post q1: self.diameterInMM > 0
            post q2: self.diameterInMM > 1\
            """);
  }

  @Test
  void preInAClassifierContextReportsError() {
    assertRejected(
        "context brakesystem::BrakeDisk pre: self.diameterInMM > 0", "operation context");
  }

  @Test
  void postInAClassifierContextReportsError() {
    assertRejected(
        "context brakesystem::BrakeDisk post: self.diameterInMM > 0", "operation context");
  }

  @Test
  void invInAnOperationContextReportsError() {
    assertRejected(OP + " inv: self.diameterInMM > 0", "inv");
  }

  // ==================== Boolean conformance ====================

  @Test
  void nonBooleanPostBodyReportsError() {
    assertFalse(eval(OP + " post: self.diameterInMM").isSuccess());
  }

  @Test
  void nonBooleanPreBodyReportsError() {
    assertFalse(eval(OP + " pre: self.diameterInMM").isSuccess());
  }

  // ==================== @pre ====================

  @Test
  void atPreInPostIsAccepted() {
    assertAccepted(OP + " post: self.diameterInMM@pre > 0");
  }

  @Test
  void atPreInInvReportsError() {
    assertRejected("context brakesystem::BrakeDisk inv: self.diameterInMM@pre > 0", "@pre");
  }

  @Test
  void atPreInPreReportsError() {
    assertRejected(OP + " pre: self.diameterInMM@pre > 0", "@pre");
  }

  @Test
  void atPreWithoutPrecedingPropertyAccessReportsError() {
    assertFalse(eval(OP + " post: self@pre = self").isSuccess());
  }

  // ==================== oclIsNew() ====================

  @Test
  void oclIsNewInPostIsAccepted() {
    assertAccepted(OP + " post: self.oclIsNew() or self.diameterInMM > 0");
  }

  @Test
  void oclIsNewInInvReportsError() {
    assertRejected("context brakesystem::BrakeDisk inv: self.oclIsNew()", "oclIsNew");
  }

  @Test
  void oclIsNewInPreReportsError() {
    assertRejected(OP + " pre: self.oclIsNew()", "oclIsNew");
  }

  @Test
  void oclIsNewOnNonObjectReceiverReportsError() {
    assertRejected(OP + " post: self.diameterInMM.oclIsNew()", "oclIsNew");
  }

  // ==================== result and parameters ====================

  @Test
  void resultInPostHasTheReturnType() {
    assertAccepted("context brakesystem::BrakeDisk::thickness(): Integer post: result > 0");
  }

  @Test
  void resultWithAWrongTypeReportsError() {
    assertFalse(
        eval("context brakesystem::BrakeDisk::thickness(): Integer post: result.size() == \"x\"")
            .isSuccess());
  }

  @Test
  void resultInPreReportsError() {
    assertRejected(
        "context brakesystem::BrakeDisk::thickness(): Integer pre: result > 0", "result");
  }

  @Test
  void resultWithoutReturnTypeIsUndefined() {
    assertFalse(eval(OP + " post: result > 0").isSuccess());
  }

  @Test
  void operationParametersResolveInPreAndPost() {
    assertAccepted(
        """
        context brakesystem::BrakeDisk::inspect(threshold: Integer)
        pre: threshold > 0
        post: self.diameterInMM > threshold\
        """);
  }

  @Test
  void undefinedParameterReportsError() {
    assertFalse(
        eval("""
        context brakesystem::BrakeDisk::inspect(threshold: Integer)
        pre: undefinedParam > 0
        post: true\
        """)
            .isSuccess());
  }
}
