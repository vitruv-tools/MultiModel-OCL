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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * {@code x.oclType()} as in plain OCL: the type of the value — the runtime class of an object, the
 * Ecore data type of a data value, the enumeration of an enum value. The result is an ordinary
 * Ecore object: its properties are available, the reflective operations ({@code eContainer()} …)
 * only on the meta-level ({@code #…#}).
 *
 * <p>Model ({@link EdgeFixture}): {@code r1 { items: a1 (SubA), b1 (SubB), a2 (SubA); others: o1,
 * o2 }}, {@code r2 { items: b2 (SubB) }}.
 */
class OclTypeTest {

  private EdgeFixture fx;

  @BeforeEach
  void createModel() {
    fx = EdgeFixture.create();
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // an object: its runtime class
        "context edge::Root inv: self.oclType() == edge::Root => 0",
        "context edge::Item inv: self.oclType() == edge::SubA => 2",
        "context edge::Item inv: self.oclType().eSuperTypes.includes(edge::Item) => 0",
        // a collection: the distinct types of its elements
        "context edge::Root inv: self.items.oclType().size() == 2 => 1",
        "context edge::Root inv: self.items.oclType().includes(edge::SubB) => 0",
        "context edge::Root inv: edge::Item.allInstances().oclType().size() == 2 => 0",
        // a data value: its Ecore data type
        "context edge::Item inv: self.name.oclType().name == 'EString' => 0",
        "context edge::Item inv: self.value.oclType().name == 'EInt' => 0",
        "context edge::Item inv: self.name.oclType().oclIsKindOf(ecore::EDataType) => 0",
        "context edge::Root inv: self.tags.oclType().isEmpty() => 0",
        // the result is an ordinary Ecore object: its properties are available …
        "context edge::Root inv: self.oclType().ePackage.name == 'edge' => 0",
        "context edge::Root inv: self.oclType().eStructuralFeatures.name.includes('items') => 0",
        // … the reflective operations on the meta-level
        "context edge::Root inv: self.#eClass().ePackage#.name == 'edge' => 0",
        "context edge::Root inv: self.oclType().#eContainer()#.oclAsType(ecore::EPackage).name"
            + " == 'edge' => 0"
      })
  void oclTypeIsTheTypeOfTheValue(String constraint, int expectedViolations) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);

    compiler.compile(constraint.replace('\'', '"'));

    assertFalse(compiler.hasErrors(), () -> constraint + " errors: " + messages(compiler));
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // reflective operations need the meta-level, also on the result of oclType()
        "context edge::Root inv: self.oclType().eContainer().notEmpty()"
            + " => only available on a mirror",
        "context edge::Item inv: self.introspect().oclType().notEmpty() => offer only eClass",
        "context edge::Item inv: self.oclType(1).notEmpty() => expects 0 arguments"
      })
  void misuseIsRejected(String constraint, String expectedMessage) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);

    compiler.compile(constraint);

    List<String> messages = messages(compiler);
    assertTrue(
        messages.stream().anyMatch(m -> m.contains(expectedMessage)),
        () -> constraint + " errors: " + messages);
  }

  private static List<String> messages(MultiModelOCLCompiler compiler) {
    return compiler.getErrors().getErrors().stream().map(e -> e.getMessage()).toList();
  }
}
