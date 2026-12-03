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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.antlr.v4.runtime.tree.ParseTree;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.vitruv.multimodelocl.DummyTestSpecification;
import tools.vitruv.multimodelocl.common.CompileError;
import tools.vitruv.multimodelocl.common.ErrorCollector;
import tools.vitruv.multimodelocl.evaluator.value.OCLElement;
import tools.vitruv.multimodelocl.evaluator.value.OCLElement.DoubleValue;
import tools.vitruv.multimodelocl.evaluator.value.OCLElement.FloatValue;
import tools.vitruv.multimodelocl.evaluator.value.Value;
import tools.vitruv.multimodelocl.symboltable.ScopeAnnotator;
import tools.vitruv.multimodelocl.symboltable.SymbolTable;
import tools.vitruv.multimodelocl.symboltable.SymbolTableBuilder;
import tools.vitruv.multimodelocl.symboltable.SymbolTableImpl;
import tools.vitruv.multimodelocl.typechecker.TypeCheckVisitor;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Regression tests for the remaining medium findings of the November 2026 audit: order of lazy
 * {@code intersection}, overflow in {@code sum()}, equality of nested sets, collection operands of
 * {@code ==}, EFloat versus Real equality, and the typing of numeric results, {@code collect} and
 * self-referencing initializers.
 */
class AuditFollowUpRegressionTest extends DummyTestSpecification {

  /** Result of passes 1 and 2: the reported error messages and the type of the root node. */
  private record Checked(List<String> errors, Type type) {}

  private Checked check(String input) {
    ParseTree tree = parse(input);
    ErrorCollector errors = new ErrorCollector();
    var spec = buildDummySpec();
    SymbolTable symbolTable = new SymbolTableImpl(spec);
    ScopeAnnotator scopes = new ScopeAnnotator();
    new SymbolTableBuilder(symbolTable, spec, errors, scopes).visit(tree);
    TypeCheckVisitor typeChecker = new TypeCheckVisitor(symbolTable, spec, errors, scopes);
    Type type = typeChecker.visit(tree);
    return new Checked(errors.getErrors().stream().map(CompileError::getMessage).toList(), type);
  }

  private void assertTypeError(String input) {
    assertTrue(!check(input).errors().isEmpty(), "expected a type error for: " + input);
  }

  @Nested
  class LazyIntersectionOrder {

    @Test
    void keepsTheReceiverOrder() {
      assertCollection(compile("Sequence{1, 2, 3}.intersection(Sequence{3, 2, 1})"), 1, 2, 3);
    }

    @Test
    void bagIntersectionKeepsTheMinimumMultiplicity() {
      assertCollection(compile("Bag{1, 1, 2}.intersection(Bag{1, 2, 2})"), 1, 2);
    }

    @Test
    void firstIsTheFirstCommonElementOfTheReceiver() {
      assertSingleInt(compile("Sequence{1, 2, 3}.intersection(Sequence{3, 2, 1}).first()"), 1);
    }
  }

  @Nested
  class SumOverflow {

    @Test
    void integerSumWrapsLikeAddition() {
      Value plus = compile("(2147483647 + 1)");
      Value sum = compile("Sequence{2147483647, 1}.sum()");
      assertTrue(Value.semanticEquals(plus, sum), "sum " + sum + " differs from + " + plus);
    }
  }

  @Nested
  class NestedSetEquality {

    @Test
    void setsOfSetsAreEqualRegardlessOfInnerOrder() {
      assertSingleInt(
          compile("Set{Set{Set{1, 4}, Set{2, 3}}, Set{Set{4, 1}, Set{2, 3}}}.size()"), 1);
    }
  }

  @Nested
  class CollectionEqualityOperands {

    @Test
    void setEqualsSetIsATypeError() {
      assertTypeError("(Set{1, 2} == Set{1, 2})");
    }

    @Test
    void sequenceNotEqualsSequenceIsATypeError() {
      assertTypeError("(Sequence{1, 2} != Sequence{2, 1})");
    }

    @Test
    void singletonOperandsStillTypeCheck() {
      assertEquals(List.of(), check("(Set{1, 2}.size() == 2)").errors());
    }
  }

  @Nested
  class FloatEquality {

    @Test
    void floatEqualsTheMatchingRealLiteral() {
      OCLElement attribute = new FloatValue(0.1f);
      OCLElement literal = new DoubleValue(0.1);
      assertTrue(OCLElement.semanticEquals(attribute, literal));
      assertTrue(OCLElement.semanticEquals(literal, attribute));
      assertEquals(OCLElement.semanticHash(attribute), OCLElement.semanticHash(literal));
    }

    @Test
    void floatOrdersLikeTheMatchingRealLiteral() {
      OCLElement attribute = new FloatValue(0.1f);
      OCLElement literal = new DoubleValue(0.1);
      assertEquals(0, OCLElement.compare(attribute, literal));
      assertEquals(0, OCLElement.compare(literal, attribute));
    }

    @Test
    void equalityStaysTransitiveForLargeIntegers() {
      OCLElement f = new FloatValue(16777216f);
      OCLElement i1 = new OCLElement.IntValue(16777216);
      OCLElement i2 = new OCLElement.IntValue(16777217);
      assertTrue(OCLElement.semanticEquals(f, i1));
      assertTrue(!OCLElement.semanticEquals(f, i2), "16777217 is not the float 16777216");
    }
  }

  @Nested
  class NumericResultTypes {

    @Test
    void sumOfMixedNumbersIsReal() {
      assertEquals(Type.DOUBLE, check("Sequence{1, 2.5}.sum()").type().getElementType());
    }

    @Test
    void avgIsReal() {
      assertEquals(Type.DOUBLE, check("Sequence{1, 2}.avg()").type().getElementType());
    }

    @Test
    void roundingResultsAreIntegersAtRuntime() {
      assertSingleInt(compile("2.5.round()"), 3);
      assertSingleInt(compile("2.7.floor()"), 2);
      assertSingleInt(compile("2.1.ceil()"), 3);
    }

    @Test
    void roundingOutsideTheIntegerRangeIsUndefined() {
      // Integer is 64 bits wide: only values beyond 2^63 are undefined
      assertSize(compile("10000000000000000000.5.round()"), 0);
      assertSize(compile("20000000000000000000.5.floor()"), 0);
      assertSingleInt(compile("3000000000.5.floor()"), 3000000000L);
    }

    @Test
    void roundingReturnsInteger() {
      assertEquals(Type.INTEGER, check("2.5.floor()").type().getElementType());
      assertEquals(Type.INTEGER, check("2.5.ceil()").type().getElementType());
      assertEquals(Type.INTEGER, check("2.5.round()").type().getElementType());
    }
  }

  @Nested
  class CollectTyping {

    @Test
    void collectOnASetIsABag() {
      Type type = check("Set{1, 2}.collect(x | 1)").type();
      assertEquals(Type.bag(Type.INTEGER).getCollectionKind(), type.getCollectionKind());
      assertSize(compile("Set{1, 2}.collect(x | 1)"), 2);
    }

    @Test
    void collectOnASequenceIsASequence() {
      Type type = check("OrderedSet{1, 2}.collect(x | 1)").type();
      assertEquals(Type.sequence(Type.INTEGER).getCollectionKind(), type.getCollectionKind());
    }
  }

  @Nested
  class SelfReferencingInitializers {

    @Test
    void letInitializerCannotSeeItsOwnVariable() {
      assertTypeError("let b = b in b");
    }

    @Test
    void letInitializerSeesTheVariableItShadows() {
      Checked checked = check("let x = 5 in let x = (x * 2) in x");
      assertEquals(List.of(), checked.errors());
      assertEquals(Type.INTEGER, checked.type().getElementType());
    }

    @Test
    void laterLetVariablesSeeEarlierOnes() {
      assertEquals(List.of(), check("let a = 1, b = a in b").errors());
    }

    @Test
    void iterateAccumulatorInitializerCannotSeeTheIteratorVariable() {
      assertTypeError("Set{1, 2}.iterate(x; acc = x | acc)");
    }

    @Test
    void iterateAccumulatorInitializerCannotSeeTheAccumulator() {
      assertTypeError("Set{1}.iterate(x; acc = acc | acc)");
    }
  }

  @Nested
  class OclAsTypeTyping {

    @Test
    void castBetweenUnrelatedTypesIsATypeError() {
      assertTypeError("\"a\".oclAsType(Integer)");
    }

    @Test
    void castToARelatedTypeTypeChecks() {
      assertEquals(List.of(), check("1.oclAsType(Real)").errors());
    }

    @Test
    void castToACollectionTypeKeepsTheReceiverKind() {
      // the evaluator casts the members and keeps the receiver's collection kind
      Type type = check("Sequence{1, 1}.oclAsType(Set(Real))").type();
      assertEquals(Type.sequence(Type.DOUBLE).getCollectionKind(), type.getCollectionKind());
    }

    @Test
    void castToACollectionTypeIsNotWrappedTwice() {
      Type type = check("Set{2.5}.oclAsType(Set(Real))").type();
      assertEquals(Type.DOUBLE, type.getElementType());
    }
  }

  @Nested
  class LazyFilterErrors {

    @Test
    void appendElsewhereStillPreventsSkippingAnOperand() {
      // append is typed as its receiver, so i is statically Integer but 'a' at runtime
      org.junit.jupiter.api.Assertions.assertThrows(
          Throwable.class,
          () ->
              compile(
                  "Sequence{1}.append(\"a\").exists(i | false and \"abc\".substring(i, i) =="
                      + " \"a\")"));
    }

    @Test
    void appendElsewhereStillForcesALazySelect() {
      org.junit.jupiter.api.Assertions.assertThrows(
          Throwable.class,
          () ->
              compile(
                  "Sequence{1}.append(\"a\").select(i | \"abc\".substring(i, i) == \"a\")"
                      + ".notEmpty()"));
    }

    @Test
    void selectReportsAnErrorOfALaterElementLikeEagerEvaluation() {
      org.junit.jupiter.api.Assertions.assertThrows(
          AssertionError.class,
          () -> compile("Sequence{\"a\", \"(\"}.select(p | \"a\".matches(p)).notEmpty()"),
          "the invalid regular expression of the second element must be reported");
    }

    @Test
    void collectReportsAnErrorOfALaterElementLikeEagerEvaluation() {
      org.junit.jupiter.api.Assertions.assertThrows(
          AssertionError.class,
          () -> compile("Sequence{\"a\", \"(\"}.collect(p | \"a\".matches(p)).includes(true)"));
    }

    @Test
    void rejectReportsAnErrorOfALaterElementLikeEagerEvaluation() {
      org.junit.jupiter.api.Assertions.assertThrows(
          AssertionError.class,
          () -> compile("Sequence{\"b\", \"(\"}.reject(p | \"a\".matches(p)).notEmpty()"));
    }
  }

  @Nested
  class IterateIncluding {

    @Test
    void sequenceAccumulatorKeepsOrderAndDuplicates() {
      assertCollection(
          compile(
              "Sequence{3, 1, 3}.iterate(x; acc : Sequence(Integer) = Sequence{0} |"
                  + " acc.including(x))"),
          0,
          3,
          1,
          3);
    }

    @Test
    void setAccumulatorDropsDuplicates() {
      assertSize(
          compile(
              "Sequence{3, 1, 3, 1}.iterate(x; acc : Set(Integer) = Set{1} | acc.including(x))"),
          2);
    }

    @Test
    void orderedSetAccumulatorKeepsFirstOccurrence() {
      assertCollection(
          compile(
              "Sequence{2, 1, 2, 3}.iterate(x; acc : OrderedSet(Integer) = OrderedSet{2} |"
                  + " acc.including(x))"),
          2,
          1,
          3);
    }

    @Test
    void argumentReadingTheAccumulatorStillWorks() {
      assertCollection(
          compile(
              "Sequence{1, 2, 3}.iterate(x; acc : Sequence(Integer) = Sequence{7} |"
                  + " acc.including(acc.size()))"),
          7,
          1,
          2,
          3);
    }

    @Test
    void largeAccumulatorIsBuiltInLinearTime() {
      long start = System.nanoTime();
      Value result =
          compile("Sequence{1..20000}.iterate(x; acc : Set(Integer) = Set{0} | acc.including(x))");
      long millis = (System.nanoTime() - start) / 1_000_000;
      assertSize(result, 20001);
      assertTrue(millis < 5_000, "took " + millis + " ms");
    }
  }

  @Nested
  class EmptyCollectionLiterals {

    @ParameterizedTest
    @ValueSource(
        strings = {
          "let s : Sequence(Integer) = Sequence{} in s",
          "let s : Set(String) = Set{} in s",
          "let s : Bag(Real) = Bag{} in s",
          "let s : OrderedSet(Boolean) = OrderedSet{} in s"
        })
    void emptyLiteralConformsToAnyElementType(String expression) {
      assertEquals(List.of(), check(expression).errors());
      assertSize(compile(expression), 0);
    }

    @Test
    void iterateWithAnEmptyInitialAccumulator() {
      assertCollection(
          compile(
              "Sequence{3, 1}.iterate(x; acc : Sequence(Integer) = Sequence{} |"
                  + " acc.including(x))"),
          3,
          1);
    }

    @Test
    void variableTakesTheDeclaredElementType() {
      assertEquals(
          Type.INTEGER,
          check("let s : Sequence(Integer) = Sequence{} in s").type().getElementType());
    }

    @Test
    void elementsAddedToAnEmptyLiteralStillHaveToMatch() {
      assertTypeError("let s : Sequence(Integer) = Sequence{}.append(\"a\") in s");
      assertTypeError("let s : Sequence(Integer) = Sequence{}.including(\"a\") in s");
    }

    @Test
    void untypedAccumulatorStartingEmptyIsNotAssumedToMatch() {
      assertTypeError(
          "let r : Sequence(Integer) = Sequence{\"a\"}.iterate(x; acc = Sequence{} |"
              + " acc.including(x)) in r");
    }

    @Test
    void emptyLiteralInsideABranchIsNotAccepted() {
      assertTypeError(
          "let s : Sequence(Integer) = if false then Sequence{} "
              + "else Sequence{1, \"a\"} endif in s");
    }

    @Test
    void collectionKindStillHasToMatch() {
      assertTypeError("let s : Sequence(Integer) = Set{} in s");
    }

    @Test
    void nonEmptyLiteralStillHasToMatchTheElementType() {
      assertTypeError("let s : Sequence(Integer) = Sequence{\"a\"} in s");
    }

    @Test
    void anyTypedCollectionStillDoesNotConform() {
      assertTypeError("let s : Sequence(Integer) = Sequence{1, \"a\"} in s");
    }
  }

  @Nested
  class RepeatedIncludes {

    @Test
    void repeatedIncludesOnAReusedCollectionIsNotQuadratic() {
      long start = System.nanoTime();
      Value result =
          compile("let s = Sequence{1..40000} in Sequence{1..40000}.forAll(x | s.includes(x))");
      long millis = (System.nanoTime() - start) / 1_000_000;
      assertSingleBool(result, true);
      assertTrue(millis < 5_000, "took " + millis + " ms");
    }

    @Test
    void includesStillComparesSemantically() {
      assertSingleBool(
          compile("let s = Sequence{1, 2.5, 3} in Sequence{1.0, 2.5, 3}.forAll(x | s.includes(x))"),
          true);
      assertSingleBool(
          compile("let s = Set{1, 2, 3} in Sequence{1, 2, 4}.forAll(x | s.includes(x))"), false);
    }
  }
}
