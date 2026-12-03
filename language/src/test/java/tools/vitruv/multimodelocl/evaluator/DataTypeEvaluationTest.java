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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import org.eclipse.emf.common.util.Enumerator;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EEnumLiteral;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.api.MultiModelOclEngine;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.result.ConstraintResult;
import tools.vitruv.multimodelocl.result.Violation;
import tools.vitruv.multimodelocl.testsupport.LiveModel;

/**
 * Enumerations and EMF number types in constraints, directly and through {@code eGet(f)} (#32).
 *
 * <ul>
 *   <li>An enumeration is a type name in {@code oclIsKindOf}/{@code oclIsTypeOf}/{@code oclAsType},
 *       unqualified ({@code Color}, as in its literals {@code Color::RED}) or qualified ({@code
 *       pal::Color}); a navigated literal ({@code Color::RED.op()}) is evaluated.
 *   <li>Enum values of generated models (Java {@link Enumerator}s) behave like those of dynamic
 *       models ({@link EEnumLiteral}s).
 *   <li>{@code ELong}, {@code EShort}, {@code EByte}, {@code EBigInteger} are Integers (64 bits),
 *       {@code EBigDecimal} is a Real, {@code EChar} a String.
 * </ul>
 *
 * <p>Model: {@code t1 { color GREEN, colors [RED, BLUE], shade DARK, l 5000000000, s 7, b 3, bi
 * 123456789012, bd 2.5, c 'x' }} and {@code t2 { color RED, colors [], shade LIGHT, l -1, s -2, b
 * 0, bi 1, bd 0.25, c 'y' }}. Each row is the body of an {@code inv} of {@code pal::Thing}; the
 * expected number is the count of violating things.
 */
class DataTypeEvaluationTest {

  /** A generated-model enum: the values EMF stores for the attribute {@code shade}. */
  enum GeneratedShade implements Enumerator {
    LIGHT,
    DARK;

    @Override
    public int getValue() {
      return ordinal();
    }

    @Override
    public String getName() {
      return name();
    }

    @Override
    public String getLiteral() {
      return name();
    }
  }

  private static final EPackage PACKAGE = createPackage();

  static {
    EPackage.Registry.INSTANCE.put(PACKAGE.getNsURI(), PACKAGE);
  }

  private LiveModel model;

  @BeforeEach
  void createModel() {
    ResourceSet rs = new ResourceSetImpl();
    rs.getResourceFactoryRegistry()
        .getExtensionToFactoryMap()
        .put("*", new XMIResourceFactoryImpl());
    Resource resource = rs.createResource(URI.createURI("memory:/things.pal"));
    resource
        .getContents()
        .add(
            thing(
                "t1",
                "GREEN",
                List.of("RED", "BLUE"),
                GeneratedShade.DARK,
                5_000_000_000L,
                (short) 7,
                (byte) 3,
                BigInteger.valueOf(123_456_789_012L),
                new BigDecimal("2.5"),
                'x'));
    resource
        .getContents()
        .add(
            thing(
                "t2",
                "RED",
                List.of(),
                GeneratedShade.LIGHT,
                -1L,
                (short) -2,
                (byte) 0,
                BigInteger.ONE,
                new BigDecimal("0.25"),
                'y'));
    model = LiveModel.of(rs, List.of(resource));
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // enumeration types, unqualified and qualified
        "self.color.oclIsKindOf(Color) => 0",
        "self.color.oclIsKindOf(pal::Color) => 0",
        "self.color.oclIsTypeOf(Color) => 0",
        "self.color.oclIsKindOf(Shade) => 2",
        "self.color.oclAsType(Color) == Color::RED => 1",
        // a navigated enum literal
        "Color::RED.oclIsKindOf(Color) => 0",
        "Color::RED.oclIsKindOf(Shade) => 2",
        "Color::RED.oclIsTypeOf(pal::Color) => 0",
        // enum values of generated models are enum values, not strings
        "self.shade.oclIsKindOf(Shade) => 0",
        "self.shade == Shade::DARK => 1",
        // oclType(): the EEnum of an enum value
        "Color::RED.oclType().name == 'Color' => 0",
        "Color::RED.oclType().oclIsKindOf(ecore::EEnum) => 0",
        "self.color.oclType().name == 'Color' => 0",
        "self.shade.oclType().name == 'Shade' => 0"
      })
  void enumerations(String body, int expectedViolations) {
    assertViolations(body, expectedViolations);
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        "'color' => self.introspect().eGet(a).oclAsType(Color).size() == 1 => 0",
        "'color' => self.introspect().eGet(a).oclAsType(pal::Color).includes(Color::GREEN) => 1",
        "'colors' => self.introspect().eGet(a).oclAsType(Color).size() == 2 => 1",
        "'color' => self.introspect().eGet(a).oclAsType(Integer).isEmpty() => 0",
        "'color' => self.introspect().eGet(a).oclAsType(String).isEmpty() => 0",
        "'name' => self.introspect().eGet(a).oclAsType(Color).isEmpty() => 0",
        "'shade' => self.introspect().eGet(a).oclAsType(Shade).size() == 1 => 0",
        "'shade' => self.introspect().eGet(a).oclAsType(Shade).includes(Shade::DARK) => 1",
        "'l' => self.introspect().eGet(a).oclAsType(Integer).sum() == self.l => 0",
        "'s' => self.introspect().eGet(a).oclAsType(Integer).sum() == self.s => 0",
        "'bi' => self.introspect().eGet(a).oclAsType(Integer).sum() == self.bi => 0",
        "'bd' => self.introspect().eGet(a).oclAsType(Real).sum() == self.bd => 0",
        "'bd' => self.introspect().eGet(a).oclAsType(Integer).isEmpty() => 0",
        "'c' => self.introspect().eGet(a).oclAsType(String).size() == 1 => 0"
      })
  void eGetResultsAreCastToTheirType(String attribute, String body, int expectedViolations) {
    assertViolations(
        "self.introspect().eClass().eAllAttributes.select(a | a.name == "
            + attribute
            + ").forAll(a | "
            + body
            + ")",
        expectedViolations);
  }

  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // ELong beyond 32 bits, typed and evaluated as Integer
        "self.l > 4000000000 => 1",
        "self.l + 1 == 5000000001 => 1",
        "self.l.oclIsKindOf(Integer) => 0",
        "self.l * 2 > self.l or self.l < 0 => 0",
        // EShort, EByte, EBigInteger, EBigDecimal, EChar
        "self.s + self.b == 10 => 1",
        "self.bi * 2 == 246913578024 => 1",
        "self.bd > 2.0 => 1",
        "self.bd.oclIsKindOf(Real) => 0",
        "self.c == 'x' => 1",
        // exact beyond 2^53, where doubles lose precision
        "Sequence{9007199254740993, 9007199254740992}.asSet().size() == 2 => 0",
        "Sequence{9007199254740993, 1}.max() == 9007199254740993 => 0",
        "9007199254740993 != 9007199254740992 => 0",
        // ... also against Reals: equality and ordering stay transitive
        "not (9007199254740993 == 9007199254740992.0) => 0",
        "9007199254740993 > 9007199254740992.0 => 0",
        "Sequence{9007199254740993, 9007199254740992.0, 9007199254740992}.asSet().size() == 2"
            + " => 0",
        "Sequence{9007199254740992, 9007199254740992.0, 9007199254740993}.asSet().size() == 2"
            + " => 0",
        "1152921504606846976 == 1152921504606846976.0 => 0",
        "2 < 2.5 and 3 > 2.5 => 0",
        "-3 < -2.5 and -2 > -2.5 => 0",
        "0 == -0.0 and not (0 < -0.0) and not (0 > -0.0) => 0",
        // 64-bit wrap-around and parsing limits
        "9223372036854775807 + 1 < 0 => 0",
        // no 32-bit wrap-around any more
        "2147483647 + 1 > 0 => 0",
        "'5000000000'.toInteger() == 5000000000 => 0"
      })
  void numberTypes(String body, int expectedViolations) {
    assertViolations(body, expectedViolations);
  }

  private void assertViolations(String body, int expectedViolations) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(model.wrapper(), null);
    String constraint = "context pal::Thing inv: " + body.replace('\'', '"');

    compiler.compile(constraint);

    assertNoErrors(compiler, constraint);
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }

  @ParameterizedTest
  @CsvSource({"Color", "pal::Color"})
  void anEnumerationIsNoContextType(String contextType) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(model.wrapper(), null);

    compiler.compile("context " + contextType + " inv: true");

    assertTrue(
        compiler.getErrors().getErrors().stream()
            .anyMatch(e -> e.getMessage().contains("cannot be a context type")),
        () -> "errors: " + messages(compiler));
  }

  /**
   * The default violation message names the element by its first three scalar attributes, whatever
   * their type: here a String, an ELong and an enum value.
   */
  @Test
  void violationMessagesShowAllScalarAttributeTypes() {
    ConstraintResult result =
        MultiModelOclEngine.forModel(model.wrapper())
            .evaluate("context pal::Thing inv: self.l < 0");

    assertEquals(
        List.of("Thing(name=\"t1\", l=\"5000000000\", color=\"GREEN\")"),
        result.getViolations().stream().map(Violation::message).toList());
  }

  /** {@code @pre} reads generated enum values as enum values, too. */
  @ParameterizedTest(name = "{0} -> {1} violations")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        "self.shade@pre.oclIsKindOf(Shade) => 0",
        "self.shade@pre == self.shade => 2",
        "self.shade@pre == Shade::DARK => 1",
        "self.introspect().eClass().eAllAttributes.select(a | a.name == 'shade')"
            + ".forAll(a | self.introspect().eGet(a)@pre.oclAsType(Shade).size() == 1) => 0"
      })
  void preStateEnumValues(String body, int expectedViolations) {
    PreState preState =
        model.edit(
            () ->
                resource()
                    .getContents()
                    .forEach(
                        t ->
                            set(
                                t,
                                "shade",
                                t.eGet(t.eClass().getEStructuralFeature("shade"))
                                        == GeneratedShade.DARK
                                    ? GeneratedShade.LIGHT
                                    : GeneratedShade.DARK)));
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(model.wrapper(), null, preState);
    String constraint = "context pal::Thing::op() post: " + body.replace('\'', '"');

    compiler.compile(constraint);

    assertNoErrors(compiler, constraint);
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }

  private Resource resource() {
    return model.modelResources().get(0);
  }

  private static void assertNoErrors(MultiModelOCLCompiler compiler, String constraint) {
    assertFalse(compiler.hasErrors(), () -> constraint + " errors: " + messages(compiler));
  }

  private static List<String> messages(MultiModelOCLCompiler compiler) {
    return compiler.getErrors().getErrors().stream().map(e -> e.getMessage()).toList();
  }

  // ==================== Model ====================

  @SuppressWarnings("java:S107")
  private static EObject thing(
      String name,
      String color,
      List<String> colors,
      GeneratedShade shade,
      long l,
      short s,
      byte b,
      BigInteger bi,
      BigDecimal bd,
      char c) {
    EClass thingClass = (EClass) PACKAGE.getEClassifier("Thing");
    EEnum colorEnum = (EEnum) PACKAGE.getEClassifier("Color");
    EObject thing = EcoreUtil.create(thingClass);
    set(thing, "name", name);
    set(thing, "color", colorEnum.getEEnumLiteral(color));
    @SuppressWarnings("unchecked")
    List<Object> colorList = (List<Object>) thing.eGet(thingClass.getEStructuralFeature("colors"));
    colors.forEach(literal -> colorList.add(colorEnum.getEEnumLiteral(literal)));
    set(thing, "shade", shade);
    set(thing, "l", l);
    set(thing, "s", s);
    set(thing, "b", b);
    set(thing, "bi", bi);
    set(thing, "bd", bd);
    set(thing, "c", c);
    return thing;
  }

  private static void set(EObject obj, String feature, Object value) {
    obj.eSet(obj.eClass().getEStructuralFeature(feature), value);
  }

  private static EPackage createPackage() {
    EcoreFactory f = EcoreFactory.eINSTANCE;
    EPackage pkg = f.createEPackage();
    pkg.setName("pal");
    pkg.setNsPrefix("pal");
    pkg.setNsURI("http://multimodelocl.test/pal");

    EEnum shade = enumeration(pkg, "Shade", "LIGHT", "DARK");
    shade.setInstanceClass(GeneratedShade.class);

    EClass thing = f.createEClass();
    thing.setName("Thing");
    pkg.getEClassifiers().add(thing);
    EEnum color = enumeration(pkg, "Color", "RED", "GREEN", "BLUE");
    attribute(thing, "name", EcorePackage.Literals.ESTRING, false);
    attribute(thing, "l", EcorePackage.Literals.ELONG, false);
    attribute(thing, "color", color, false);
    attribute(thing, "colors", color, true);
    attribute(thing, "shade", shade, false);
    attribute(thing, "s", EcorePackage.Literals.ESHORT, false);
    attribute(thing, "b", EcorePackage.Literals.EBYTE, false);
    attribute(thing, "bi", EcorePackage.Literals.EBIG_INTEGER, false);
    attribute(thing, "bd", EcorePackage.Literals.EBIG_DECIMAL, false);
    attribute(thing, "c", EcorePackage.Literals.ECHAR, false);
    return pkg;
  }

  private static EEnum enumeration(EPackage pkg, String name, String... literals) {
    EEnum eEnum = EcoreFactory.eINSTANCE.createEEnum();
    eEnum.setName(name);
    for (String literalName : literals) {
      EEnumLiteral literal = EcoreFactory.eINSTANCE.createEEnumLiteral();
      literal.setName(literalName);
      literal.setValue(eEnum.getELiterals().size());
      eEnum.getELiterals().add(literal);
    }
    pkg.getEClassifiers().add(eEnum);
    return eEnum;
  }

  private static void attribute(EClass owner, String name, EClassifier type, boolean many) {
    EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
    attribute.setName(name);
    attribute.setEType(type);
    attribute.setUpperBound(many ? -1 : 1);
    attribute.setUnique(false);
    owner.getEStructuralFeatures().add(attribute);
  }
}
