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

package tools.vitruv.multimodelocl.types;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.junit.jupiter.api.Test;

/** Which single-valued attributes EMF can never return {@code null} for. */
class NullableAttributesTest {

  private static EAttribute attribute(EClassifier type, String defaultValue) {
    EAttribute attribute = EcoreFactory.eINSTANCE.createEAttribute();
    attribute.setName("a");
    attribute.setEType(type);
    attribute.setDefaultValueLiteral(defaultValue);
    return attribute;
  }

  @Test
  void primitiveAttributeIsNeverNull() {
    assertTrue(NullableAttributes.isNeverNull(attribute(EcorePackage.Literals.EINT, null)));
    assertTrue(NullableAttributes.isNeverNull(attribute(EcorePackage.Literals.EBOOLEAN, null)));
  }

  @Test
  void objectAttributeWithDefaultCanStillBeSetToNull() {
    assertFalse(
        NullableAttributes.isNeverNull(attribute(EcorePackage.Literals.EINTEGER_OBJECT, "0")));
    assertFalse(NullableAttributes.isNeverNull(attribute(EcorePackage.Literals.ESTRING, "x")));
  }

  @Test
  void enumAttributeIsNeverNullOnlyWithLiterals() {
    EEnum empty = EcoreFactory.eINSTANCE.createEEnum();
    empty.setName("Empty");
    assertFalse(NullableAttributes.isNeverNull(attribute(empty, null)));

    EEnum color = EcoreFactory.eINSTANCE.createEEnum();
    color.setName("Color");
    var red = EcoreFactory.eINSTANCE.createEEnumLiteral();
    red.setName("RED");
    color.getELiterals().add(red);
    assertTrue(NullableAttributes.isNeverNull(attribute(color, null)));
  }
}
