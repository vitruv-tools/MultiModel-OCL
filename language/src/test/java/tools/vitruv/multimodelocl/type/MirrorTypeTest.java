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

package tools.vitruv.multimodelocl.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.types.Type;

/** Unit tests for {@code Mirror(T)}: construction, naming, equality and conformance. */
class MirrorTypeTest {

  private static Type component;
  private static Type port;
  private static Type specialPort;
  private static Type eObject;

  @BeforeAll
  static void createMetamodel() {
    EPackage pkg = EcoreFactory.eINSTANCE.createEPackage();
    pkg.setName("comp");
    EClass componentClass = eClass(pkg, "Component");
    EClass portClass = eClass(pkg, "Port");
    EClass specialPortClass = eClass(pkg, "SpecialPort");
    specialPortClass.getESuperTypes().add(portClass);
    component = Type.metaclassType(componentClass);
    port = Type.metaclassType(portClass);
    specialPort = Type.metaclassType(specialPortClass);
    eObject = Type.metaclassType(EcorePackage.Literals.EOBJECT);
  }

  private static EClass eClass(EPackage pkg, String name) {
    EClass result = EcoreFactory.eINSTANCE.createEClass();
    result.setName(name);
    pkg.getEClassifiers().add(result);
    return result;
  }

  @Test
  void mirrorExposesMirroredType() {
    Type mirror = Type.mirror(port);
    assertTrue(mirror.isMirrorType());
    assertSame(port, mirror.getMirroredType());
    assertFalse(port.isMirrorType());
    assertFalse(mirror.isMetaclassType());
  }

  @Test
  void mirrorOfSingletonUnwrapsToElementType() {
    assertEquals(Type.mirror(port), Type.mirror(Type.singleton(port)));
  }

  @Test
  void mirrorName() {
    assertEquals("Mirror(comp::Port)", Type.mirror(port).getTypeName());
    assertEquals("?Mirror(comp::Port)?", Type.optional(Type.mirror(port)).getTypeName());
  }

  @Test
  void equalityFollowsMirroredType() {
    assertEquals(Type.mirror(port), Type.mirror(port));
    assertEquals(Type.mirror(port).hashCode(), Type.mirror(port).hashCode());
    assertNotEquals(Type.mirror(port), Type.mirror(component));
    assertNotEquals(Type.mirror(port), port);
  }

  @Test
  void mirrorConformanceFollowsMirroredType() {
    assertTrue(Type.mirror(specialPort).isConformantTo(Type.mirror(port)));
    assertTrue(Type.mirror(port).isConformantTo(Type.mirror(port)));
    assertFalse(Type.mirror(port).isConformantTo(Type.mirror(specialPort)));
    assertFalse(Type.mirror(port).isConformantTo(Type.mirror(component)));
  }

  @Test
  void everyMirrorConformsToMirrorOfEObject() {
    assertTrue(Type.mirror(port).isConformantTo(Type.mirror(eObject)));
    assertFalse(Type.mirror(eObject).isConformantTo(Type.mirror(port)));
  }

  @Test
  void everyMetaclassConformsToEObject() {
    assertTrue(port.isConformantTo(eObject));
    assertTrue(Type.metaclassType(EcorePackage.Literals.ECLASS).isConformantTo(eObject));
    assertFalse(eObject.isConformantTo(port));
  }

  @Test
  void mirrorAndModelLevelAreSeparate() {
    assertFalse(Type.mirror(port).isConformantTo(port));
    assertFalse(port.isConformantTo(Type.mirror(port)));
    assertFalse(Type.mirror(port).isConformantTo(eObject));
  }

  @Test
  void mirrorConformsToAnyAndError() {
    assertTrue(Type.mirror(port).isConformantTo(Type.ANY));
    assertTrue(Type.mirror(port).isConformantTo(Type.ERROR));
  }

  @Test
  void collectionsOfMirrorsConformElementWise() {
    assertTrue(
        Type.orderedSet(Type.mirror(specialPort)).isConformantTo(Type.set(Type.mirror(port))));
    assertFalse(Type.set(Type.mirror(port)).isConformantTo(Type.set(port)));
    assertTrue(Type.singleton(Type.mirror(port)).isConformantTo(Type.mirror(port)));
    assertTrue(
        Type.optional(Type.mirror(port)).isConformantTo(Type.optional(Type.mirror(eObject))));
  }

  @Test
  void commonSuperTypeOfMirrors() {
    assertEquals(
        Type.mirror(port), Type.commonSuperType(Type.mirror(specialPort), Type.mirror(port)));
    assertEquals(
        Type.mirror(eObject), Type.commonSuperType(Type.mirror(port), Type.mirror(component)));
  }
}
