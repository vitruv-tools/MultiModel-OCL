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

package tools.vitruv.multimodelocl.symboltable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EEnumLiteral;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.vitruv.multimodelocl.compiler.MultiModelOCLCompiler;
import tools.vitruv.multimodelocl.testsupport.LiveModel;

/**
 * An unqualified type name that names an enumeration and a class, or several enumerations, is an
 * error that lists the candidates instead of binding silently to the first one; the qualified names
 * stay unambiguous. Equally named classes keep resolving to the first one, as before.
 *
 * <p>Metamodels (names chosen to occur in no other test, as they are registered globally): {@code
 * clashA { class Hue, class ClashThing }}, {@code clashB { enum Hue {LIGHT}, enum Tint {T1} }},
 * {@code clashC { enum Tint {T2} }} and, for the order of class and enum literal in qualified
 * names, {@code Mode { class ON }} next to {@code clashB}'s {@code enum Mode {ON}}. The model holds
 * one {@code ClashThing}.
 */
class AmbiguousTypeNameTest {

  private static final List<EPackage> PACKAGES = createPackages();

  static {
    PACKAGES.forEach(p -> EPackage.Registry.INSTANCE.put(p.getNsURI(), p));
  }

  private LiveModel model;

  @BeforeEach
  void createModel() {
    ResourceSet rs = new ResourceSetImpl();
    rs.getResourceFactoryRegistry()
        .getExtensionToFactoryMap()
        .put("*", new XMIResourceFactoryImpl());
    Resource resource = rs.createResource(URI.createURI("memory:/clash.clashA"));
    EClass clashThing = (EClass) PACKAGES.get(0).getEClassifier("ClashThing");
    resource.getContents().add(EcoreUtil.create(clashThing));
    model = LiveModel.of(rs, List.of(resource));
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        // an enumeration and a class
        "context clashA::ClashThing inv: self.oclIsKindOf(Hue)"
            + " => Ambiguous type name 'Hue': it names class clashA::Hue and enumeration"
            + " clashB::Hue",
        "context Hue inv: true => Ambiguous type name 'Hue'",
        "context clashA::ClashThing inv: let h : Hue = null in true => Ambiguous type name 'Hue'",
        // two enumerations
        "context clashA::ClashThing inv: self.oclIsKindOf(Tint)"
            + " => Ambiguous type name 'Tint': it names enumeration clashB::Tint and enumeration"
            + " clashC::Tint"
      })
  void ambiguousShortNamesAreErrors(String constraint, String expectedMessage) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(model.wrapper(), null);

    compiler.compile(constraint);

    List<String> messages = messages(compiler);
    assertTrue(
        messages.stream().anyMatch(m -> m.contains(expectedMessage)),
        () -> constraint + " errors: " + messages);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = "=>",
      quoteCharacter = '"',
      value = {
        "context clashA::ClashThing inv: not self.oclIsKindOf(clashA::Hue) => 0",
        "context clashA::ClashThing inv: not self.oclIsKindOf(clashB::Hue) => 0",
        "context clashA::ClashThing inv: not self.oclIsKindOf(clashC::Tint) => 0",
        "context clashA::ClashThing inv: self.oclIsKindOf(ClashThing) => 0",
        "context ClashThing inv: true => 0",
        // Mode::ON is both the class ON of metamodel Mode and the literal ON of enum Mode; the
        // evaluator takes the class like the type checker; as a value it is its EClass (#34)
        "context clashA::ClashThing inv: Mode::ON.oclIsKindOf(ecore::EClass) => 0"
      })
  void qualifiedAndUniqueNamesResolve(String constraint, int expectedViolations) {
    MultiModelOCLCompiler compiler = new MultiModelOCLCompiler(model.wrapper(), null);

    compiler.compile(constraint);

    assertTrue(!compiler.hasErrors(), () -> constraint + " errors: " + messages(compiler));
    assertEquals(
        expectedViolations, compiler.getLastEvaluator().getViolationRecords().size(), constraint);
  }

  @Test
  void ambiguityOfListsTheCandidates() {
    SymbolTable symbolTable = new SymbolTableImpl(model.wrapper());

    assertEquals(null, symbolTable.lookupType("Hue"));
    assertTrue(symbolTable.ambiguityOf("Hue").contains("qualify it, e.g. '"));
    assertEquals(null, symbolTable.ambiguityOf("ClashThing"));
    assertEquals(null, symbolTable.ambiguityOf("clashA::Hue"));
    assertEquals(null, symbolTable.ambiguityOf("Integer"));
  }

  private static List<String> messages(MultiModelOCLCompiler compiler) {
    return compiler.getErrors().getErrors().stream().map(e -> e.getMessage()).toList();
  }

  // ==================== Metamodels ====================

  private static List<EPackage> createPackages() {
    EPackage clashA = pkg("clashA");
    eClass(clashA, "Hue");
    eClass(clashA, "ClashThing");
    EPackage clashB = pkg("clashB");
    enumeration(clashB, "Hue", "LIGHT");
    enumeration(clashB, "Tint", "T1");
    enumeration(clashB, "Mode", "ON");
    EPackage clashC = pkg("clashC");
    enumeration(clashC, "Tint", "T2");
    EPackage mode = pkg("Mode");
    eClass(mode, "ON");
    return List.of(clashA, clashB, clashC, mode);
  }

  private static EPackage pkg(String name) {
    EPackage pkg = EcoreFactory.eINSTANCE.createEPackage();
    pkg.setName(name);
    pkg.setNsPrefix(name);
    pkg.setNsURI("http://multimodelocl.test/ambiguity/" + name);
    return pkg;
  }

  private static void eClass(EPackage pkg, String name) {
    EClass eClass = EcoreFactory.eINSTANCE.createEClass();
    eClass.setName(name);
    pkg.getEClassifiers().add(eClass);
  }

  private static void enumeration(EPackage pkg, String name, String literalName) {
    EEnum eEnum = EcoreFactory.eINSTANCE.createEEnum();
    eEnum.setName(name);
    EEnumLiteral literal = EcoreFactory.eINSTANCE.createEEnumLiteral();
    literal.setName(literalName);
    eEnum.getELiterals().add(literal);
    pkg.getEClassifiers().add(eEnum);
  }
}
