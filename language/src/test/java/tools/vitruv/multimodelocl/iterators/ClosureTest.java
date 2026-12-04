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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * {@code src.closure(x | body)} as in OCL 2.4: every element reachable from the source by applying
 * the body transitively, each once (cycle safe); a source element only if it is reached again. An
 * ordered source gives an ordered set in depth-first pre-order, any other source a set.
 *
 * <p>Model ({@link EdgeFixture}, with an added cycle): {@code r1 { items: a1, b1, a2 }}, {@code r2
 * { items: b2 }}; {@code a1.next = b1}, {@code b1.next = a1} (a cycle), {@code b1.refs = [a1, a2]}.
 */
class ClosureTest {

  private EdgeFixture fx;

  @BeforeEach
  void createModel() {
    fx = EdgeFixture.create();
    EObject b1 = fx.find("b1");
    b1.eSet(EdgeFixture.feature(b1, "next"), fx.find("a1"));
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // a single-valued reference with a cycle: a1 -> b1 -> a1, each once
        "context edge::Item inv: self.name == 'a1' implies self.closure(i | i.next).size() == 2"
            + " => 0",
        "context edge::Item inv: self.name == 'a1'"
            + " implies self.closure(i | i.next).first().name == 'b1'"
            + " and self.closure(i | i.next).last().name == 'a1' => 0",
        // the source is included only if it is reached again
        "context edge::Item inv: self.closure(i | i.next).includes(self) => 2",
        "context edge::Item inv: self.name == 'a2' implies self.closure(i | i.next).isEmpty() => 0",
        // a many-valued reference
        "context edge::Item inv: self.name == 'b1'"
            + " implies self.closure(i | i.refs).size() == 2"
            + " and self.closure(i | i.refs).name.includesAll(Set{'a1', 'a2'}) => 0",
        // depth-first pre-order for an ordered source: b1.refs = [a1, a2] reached from b1
        "context edge::Root inv: self.items.size() == 1"
            + " or self.items.closure(i | i.refs).first().name == 'a1'"
            + " and self.items.closure(i | i.refs).last().name == 'a2' => 0",
        // classes as values: the transitive supertypes
        "context edge::Root inv: edge::SubA.closure(c | c.eSuperTypes).size() == 1"
            + " and edge::SubA.closure(c | c.eSuperTypes).includes(edge::Item) => 0",
        "context edge::Root inv: edge::Root.closure(c | c.eSuperTypes).isEmpty() => 0",
        // data values, unordered source: a set
        "context edge::Root inv: Set{1}.closure(x | if x < 5 then x + 1 else x endif)"
            + ".size() == 4 and Set{1}.closure(x | if x < 5 then x + 1 else x endif)"
            + ".includesAll(Set{2, 3, 4, 5}) => 0",
        // empty source
        "context edge::Root inv: edge::Item.allDirectInstances().closure(i | i.next).isEmpty()"
            + " => 0",
        // depth-first pre-order on a tree three levels deep: 1 -> 2 (-> 4, 5), 3 (-> 6, 7);
        // breadth-first would give 2, 3, 4, …
        "context edge::Root inv: Sequence{1}.closure(x | Sequence{2 * x, 2 * x + 1}"
            + ".select(y | y < 8)).at(2) == 4 => 0",
        "context edge::Root inv: Sequence{1}.closure(x | Sequence{2 * x, 2 * x + 1}"
            + ".select(y | y < 8)).at(4) == 3 => 0",
        // a bag with duplicates gives a set without them
        "context edge::Root inv: Bag{1, 1}.closure(x | Bag{2, 2}).size() == 1 => 0",
        // the language's equality: 1 and 1.0 are the same element
        "context edge::Root inv: Sequence{0.5}.closure(x | Sequence{1, 1.0}).size() == 1 => 0",
        // an optional receiver: empty for a2, b2; a1 and b1 reach each other through the cycle
        "context edge::Item inv: self.next.closure(i | i.next).isEmpty() => 2",
        // a lazy receiver
        "context edge::Root inv: self.items.select(i | true).closure(i | i.refs).size()"
            + " == self.items.closure(i | i.refs).size() => 0",
        // shadowing: the closure variable hides an outer one only inside the body
        "context edge::Root inv: let i = 100 in"
            + " Sequence{1}.closure(i | Sequence{i + 1}.select(x | x < 4)).size() == 2"
            + " and i == 100 => 0",
        // nested in another iterator, with the outer variable in the body
        "context edge::Root inv: self.items.forAll(o |"
            + " o.closure(i | i.next).forAll(j | j.oclIsKindOf(edge::Item))) => 0",
        "context edge::Root inv: Sequence{1}.closure(x | Sequence{1}.closure(y | Sequence{y + 1}"
            + ".select(z | z < 3)).select(z | z > x)).size() == 1 => 0",
        // on mirrors: from Mirror(ecore::EObject)
        "context edge::Root inv: self.introspect().eContents().closure(m | m.eContents()).size()"
            + " == self.introspect().eAllContents().size() - self.introspect().eContents().size()"
            + " => 0"
      })
  void closureFollowsTheBodyTransitively(String constraint, int expectedViolations) {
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
        // the body must yield elements of the source's element type
        "context edge::Item inv: self.closure(i | i.owner).notEmpty() => closure body must yield",
        "context edge::Item inv: self.closure(i, j | i.next).notEmpty() => one iterator variable",
        "context edge::Item inv: self.closure(i).notEmpty() => requires '| <body>'",
        "context edge::Item inv: self.name.size().closure(i | i).notEmpty()"
            + " => requires a collection",
        // a nested collection is no element of the source type
        "context edge::Item inv: Sequence{1}.closure(x | Sequence{Sequence{x + 1}}).notEmpty()"
            + " => closure body must yield",
        // Mirror(ecore::EObject) is no Mirror(edge::Item): start from Mirror(ecore::EObject)
        "context edge::Item inv: self.introspect().closure(m | m.eContents()).notEmpty()"
            + " => closure body must yield"
      })
  void misuseIsRejected(String constraint, String expectedMessage) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);

    compiler.compile(constraint);

    List<String> messages = messages(compiler);
    assertTrue(compiler.hasErrors(), () -> constraint + " should not compile");
    String expected = expectedMessage == null ? "" : expectedMessage;
    assertTrue(
        messages.stream().anyMatch(m -> m.contains(expected)),
        () -> constraint + " errors: " + messages);
  }

  private static List<String> messages(MultiModelOCLCompiler compiler) {
    return compiler.getErrors().getErrors().stream().map(e -> e.getMessage()).toList();
  }

  @org.junit.jupiter.api.Test
  void endlessClosureStopsAtTheLimit() {
    String previous = System.setProperty("multimodelocl.closure.limit", "100");
    try {
      MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);

      compiler.compile("context edge::Root inv: Set{1}.closure(x | x + 1).size() > 0");

      assertTrue(
          messages(compiler).stream().anyMatch(m -> m.contains("reached more than 100 elements")),
          () -> "errors: " + messages(compiler));
    } finally {
      if (previous == null) {
        System.clearProperty("multimodelocl.closure.limit");
      } else {
        System.setProperty("multimodelocl.closure.limit", previous);
      }
    }
  }
}
