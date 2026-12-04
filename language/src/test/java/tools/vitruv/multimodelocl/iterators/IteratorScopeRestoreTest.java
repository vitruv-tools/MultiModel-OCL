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

package tools.vitruv.multimodelocl.iterators;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * Regression: an iterator variable that hides an outer variable is visible only inside the body,
 * also when the body holds a lazy iterator ({@code select()}) that is drained after the body. The
 * evaluator used to return to the enclosing scope of the inner iterator — the outer iterator's — so
 * after the expression {@code i} still meant the outer iterator variable.
 */
class IteratorScopeRestoreTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "let i = 100 in Sequence{1}.collect(i | Sequence{i + 1}.select(x | x < 4)).size() == 1"
            + " and i == 100",
        "let i = 100 in Sequence{1}.collectNested(i | Sequence{i + 1}.select(x | x < 4)).size()"
            + " == 1 and i == 100",
        "let i = 100 in Sequence{1}.closure(i | Sequence{i + 1}.select(x | x < 4)).size() == 2"
            + " and i == 100",
        "let i = 100 in Sequence{1}.forAll(i | Sequence{i + 1}.select(x | x < 4).notEmpty())"
            + " and i == 100"
      })
  void outerVariableIsVisibleAgainAfterTheIterator(String body) {
    MultiModelOCLCompiler compiler =
        new MultiModelOCLCompiler(EdgeFixture.create().model().wrapper(), null);

    compiler.compile("context edge::Root inv: " + body);

    assertFalse(compiler.hasErrors(), () -> body + " " + compiler.getErrors().getErrors());
    assertEquals(0, compiler.getLastEvaluator().getViolationRecords().size(), body);
  }
}
