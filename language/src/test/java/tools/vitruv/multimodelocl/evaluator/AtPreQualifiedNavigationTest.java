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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * {@code @pre} after a navigation that starts at a qualified metaclass (e.g. {@code
 * edge::Item.allInstances().value@pre}) reads the pre-state, like {@code @pre} after any other
 * navigation.
 */
class AtPreQualifiedNavigationTest {

  @Test
  void preStateOfAQualifiedNavigationIsRead() {
    EdgeFixture fx = EdgeFixture.create();
    // values 5, 3, 7, 9 sum to 24 in the pre-state; the edit raises a1 from 5 to 9
    PreState preState =
        fx.model()
            .edit(
                () -> {
                  EObject a1 = fx.find("a1");
                  a1.eSet(EdgeFixture.feature(a1, "value"), 9);
                });
    MultiModelOCLCompiler compiler =
        new MultiModelOCLCompiler(fx.model().wrapper(), null, preState);

    compiler.compile(
        "context edge::Root::op() post sumBefore: edge::Item.allInstances().value@pre.sum() == 24");

    assertFalse(compiler.hasErrors(), () -> "errors: " + compiler.getErrors().getErrors());
    assertTrue(
        compiler.getLastEvaluator().getViolationRecords().isEmpty(),
        "the pre-state sum is 24, the post-state sum 28");
  }
}
