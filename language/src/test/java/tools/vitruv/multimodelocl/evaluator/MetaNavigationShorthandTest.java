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
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.common.CompileError;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.testsupport.EdgeFixture;

/**
 * The shorthand {@code #…#} for linguistic navigation (#33): {@code self.#e1. … .en#} means {@code
 * self.introspect().e1. … .en}, followed by {@code element()} if the chain ends on mirrors
 * (element-wise on collections) and by nothing if it ends on Ecore objects or plain values.
 *
 * <p>Each pair is a shorthand and its long form; both must type-check and evaluate alike — the same
 * violating context instances — and be equal to each other ({@code short == long}, which also
 * requires equal static types). Model: {@link EdgeFixture}.
 */
class MetaNavigationShorthandTest {

  private EdgeFixture fx;

  @BeforeEach
  void createModel() {
    fx = EdgeFixture.create();
  }

  @ParameterizedTest(name = "{1}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // ends on a mirror: element() is appended
        "edge::Item"
            + " => self.#eContainer()#.forAll(c | c.oclIsKindOf(edge::Root))"
            + " => self.introspect().eContainer().element().forAll(c | c.oclIsKindOf(edge::Root))",
        "edge::Root"
            + " => self.#eContents()#.size() == 5"
            + " => self.introspect().eContents().element().size() == 5",
        "edge::Root"
            + " => self.#eContents().eContainer()#.size() == 1"
            + " => self.introspect().eContents().eContainer().element().size() == 1",
        "edge::Root"
            + " => self.#eAllContents()#.first() == self.items.first()"
            + " => self.introspect().eAllContents().element().first() == self.items.first()",
        // ends on an Ecore object or a plain value: the closing # adds nothing
        "edge::Root"
            + " => self.#eClass()#.name == 'Root'"
            + " => self.introspect().eClass().name == 'Root'",
        "edge::Item"
            + " => self.#eClass().name# == 'SubA'"
            + " => self.introspect().eClass().name == 'SubA'",
        "edge::Item"
            + " => self.#eContainingFeature()#.name.includes('items')"
            + " => self.introspect().eContainingFeature().name.includes('items')",
        // a collection receiver: element-wise
        "edge::Root"
            + " => edge::Item.allInstances().#eContainer()#.size() == 2"
            + " => edge::Item.allInstances().introspect().eContainer().element().size() == 2",
        "edge::Root"
            + " => self.items.#eClass()#.name.includes('SubB')"
            + " => self.items.introspect().eClass().name.includes('SubB')",
        // eGet: an EReference argument yields mirrors (element() appended), any other feature
        // values of statically unknown type (nothing appended, cast afterwards)
        "edge::Root"
            + " => self.introspect().eClass().eAllReferences.select(r | r.name == 'items')"
            + ".forAll(r | self.#eGet(r)#.size() == self.items.size())"
            + " => self.introspect().eClass().eAllReferences.select(r | r.name == 'items')"
            + ".forAll(r | self.introspect().eGet(r).element().size() == self.items.size())",
        "edge::Item"
            + " => self.introspect().eClass().eAllAttributes.select(a | a.name == 'value')"
            + ".forAll(a | self.#eGet(a)#.oclAsType(Integer).sum() == self.value)"
            + " => self.introspect().eClass().eAllAttributes.select(a | a.name == 'value')"
            + ".forAll(a | self.introspect().eGet(a).oclAsType(Integer).sum() == self.value)",
        // navigation continues after the closing #
        "edge::Item"
            + " => self.#eContainer()#.oclAsType(edge::Root).items.size() == 3"
            + " => self.introspect().eContainer().element().oclAsType(edge::Root).items.size()"
            + " == 3",
        // the closing # decides by the static type: an OclAny end gets no element(), like the
        // long form, although its values are mirrors
        "edge::Root"
            + " => self.#eContents().collect(m | m.oclAsType(OclAny))#.size() == 5"
            + " => self.introspect().eContents().collect(m | m.oclAsType(OclAny)).size() == 5",
        // an empty mirror end
        "edge::Root"
            + " => self.#eContainer()#.isEmpty()"
            + " => self.introspect().eContainer().element().isEmpty()",
        // a shorthand inside an iterator or let body of a shorthand is an expression of its own
        "edge::Root"
            + " => self.#eContents().select(m | self.#eClass()#.name == 'Root')#.size() == 5"
            + " => self.introspect().eContents().select(m | self.introspect().eClass().name"
            + " == 'Root').element().size() == 5",
        "edge::Item"
            + " => let c = self.#eClass()# in c.name == 'SubA'"
            + " => let c = self.introspect().eClass() in c.name == 'SubA'",
        // element() inside leaves the meta-level early, as in the long form
        "edge::Root => self.#element()# == self => self.introspect().element() == self",
        // a qualified receiver
        "edge::Root"
            + " => edge::Root.allInstances().#eContents()#.size() == 6"
            + " => edge::Root.allInstances().introspect().eContents().element().size() == 6"
      })
  void shorthandEqualsLongForm(String context, String shorthand, String longForm) {
    assertSameResult(
        new MultiModelOCLCompiler(fx.model().wrapper(), null), context, "inv", shorthand, longForm);
  }

  /** {@code @pre} inside {@code #…#} reads the pre-state like in the long form. */
  @Nested
  class AtPre {

    private PreState preState;

    @BeforeEach
    void recordTransaction() {
      preState = fx.model().edit(() -> EdgeFixture.list(fx.root(2), "items").add(fx.find("a2")));
    }

    @ParameterizedTest(name = "{1}")
    @CsvSource(
        delimiterString = "=>",
        quoteCharacter = '"',
        value = {
          "edge::Item"
              + " => self.#eContainer()@pre# == self.#eContainer()#"
              + " => self.introspect().eContainer()@pre.element()"
              + " == self.introspect().eContainer().element()",
          "edge::Root"
              + " => self.#eContents()@pre#.size() == 5"
              + " => self.introspect().eContents()@pre.element().size() == 5",
          "edge::Item"
              + " => self.#eContainer()@pre.eContents()@pre#.size() == 5"
              + " => self.introspect().eContainer()@pre.eContents()@pre.element().size() == 5",
          "edge::Item"
              + " => self.#eClass().name@pre# == 'SubA'"
              + " => self.introspect().eClass().name@pre == 'SubA'",
          "edge::Root"
              + " => edge::Root.allInstances().#eContents()@pre#.size() == 6"
              + " => edge::Root.allInstances().introspect().eContents()@pre.element().size() == 6"
        })
    void preStateEqualsLongForm(String context, String shorthand, String longForm) {
      assertSameResult(
          new MultiModelOCLCompiler(fx.model().wrapper(), null, preState),
          context,
          "post",
          shorthand,
          longForm);
    }

    @Test
    void preAfterTheClosingHashAsksToWriteItInside() {
      MultiModelOCLCompiler compiler =
          new MultiModelOCLCompiler(fx.model().wrapper(), null, preState);
      String constraint = "context edge::Item::op() post: self.#eClass().name#@pre == \"SubA\"";

      compiler.compile(constraint);

      List<CompileError> errors = compiler.getErrors().getErrors();
      assertTrue(
          errors.stream()
              .anyMatch(
                  e ->
                      e.getMessage().contains("cannot follow a '#…#'")
                          && e.getColumn() == constraint.indexOf("@pre")),
          () -> errors.stream().map(e -> e.getColumn() + ": " + e.getMessage()).toList() + "");
    }
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // nested #…# is not allowed
        "self.#eContainer().#eContents()##.isEmpty() => #eContents",
        // errors point to the original text
        "self.#eConteiner()#.isEmpty() => eConteiner",
        "self.#eContainer().name#.isEmpty() => name",
        "self.#eSet()#.isEmpty() => eSet",
        "self.items.name.#eClass()#.isEmpty() => #"
      })
  void errorsPointToTheShorthand(String body, String errorToken) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(fx.model().wrapper(), null);
    String prefix = "context edge::Root inv: ";

    compiler.compile(prefix + body);

    List<CompileError> errors = compiler.getErrors().getErrors();
    assertFalse(errors.isEmpty(), () -> body + " should not compile");
    int expectedColumn = prefix.length() + body.indexOf(errorToken);
    assertTrue(
        errors.stream().anyMatch(e -> e.getLine() == 1 && e.getColumn() == expectedColumn),
        () ->
            body
                + ": expected an error at column "
                + expectedColumn
                + ", got "
                + errors.stream().map(e -> e.getColumn() + ": " + e.getMessage()).toList());
  }

  private static void assertSameResult(
      MultiModelOCLCompiler compiler,
      String context,
      String kind,
      String shorthand,
      String longForm) {
    // pre/post blocks belong to an operation context
    String header = "inv".equals(kind) ? context : context + "::op()";
    String prefix = "context " + header + " " + kind + ": ";
    List<EObject> shortViolations = violations(compiler, prefix + shorthand.replace('\'', '"'));
    List<EObject> longViolations = violations(compiler, prefix + longForm.replace('\'', '"'));
    assertEquals(longViolations, shortViolations, shorthand);
    // equal results and equal static types (a type mismatch would not compile)
    String both = "(" + shorthand + ") == (" + longForm + ")";
    assertEquals(List.of(), violations(compiler, prefix + both.replace('\'', '"')), both);
  }

  private static List<EObject> violations(MultiModelOCLCompiler compiler, String constraint) {
    compiler.compile(constraint);
    assertFalse(
        compiler.hasErrors(),
        () ->
            constraint
                + " errors: "
                + compiler.getErrors().getErrors().stream().map(e -> e.getMessage()).toList());
    return compiler.getLastEvaluator().getViolationRecords().stream()
        .map(EvaluationVisitor.ViolationRecord::instance)
        .toList();
  }
}
