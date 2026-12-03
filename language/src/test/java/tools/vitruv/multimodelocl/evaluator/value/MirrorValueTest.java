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

package tools.vitruv.multimodelocl.evaluator.value;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EcoreFactory;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Equality, hashing and ordering of {@link OCLElement.MirrorValue} (#32): two mirrors are equal iff
 * they mirror the same element, and a mirror never equals the element it mirrors.
 */
class MirrorValueTest {

  private final EObject a = EcoreFactory.eINSTANCE.createEClass();
  private final EObject b = EcoreFactory.eINSTANCE.createEClass();

  @Test
  void mirrorsOfTheSameElementAreEqual() {
    OCLElement m1 = new OCLElement.MirrorValue(a);
    OCLElement m2 = new OCLElement.MirrorValue(a);

    assertTrue(OCLElement.semanticEquals(m1, m2));
    assertEquals(OCLElement.semanticHash(m1), OCLElement.semanticHash(m2));
    assertEquals(0, OCLElement.compare(m1, m2));
  }

  @Test
  void mirrorsOfDifferentElementsDiffer() {
    OCLElement m1 = new OCLElement.MirrorValue(a);
    OCLElement m2 = new OCLElement.MirrorValue(b);

    assertFalse(OCLElement.semanticEquals(m1, m2));
    assertNotEquals(0, OCLElement.compare(m1, m2));
    assertEquals(
        -Integer.signum(OCLElement.compare(m1, m2)), Integer.signum(OCLElement.compare(m2, m1)));
  }

  @Test
  void mirrorNeverEqualsTheMirroredElement() {
    OCLElement mirror = new OCLElement.MirrorValue(a);
    OCLElement element = new OCLElement.MetaclassValue(a);

    assertFalse(OCLElement.semanticEquals(mirror, element));
    assertFalse(OCLElement.semanticEquals(element, mirror));
    assertNotEquals(0, OCLElement.compare(mirror, element));
  }

  @Test
  void mirrorIsNoModelInstance() {
    OCLElement mirror = new OCLElement.MirrorValue(a);

    assertNull(mirror.tryGetInstance());
    assertNull(mirror.getEClass());
  }

  @Test
  void setOfMirrorsKeepsOneMirrorPerElement() {
    List<OCLElement> mirrors =
        List.of(
            new OCLElement.MirrorValue(a),
            new OCLElement.MirrorValue(b),
            new OCLElement.MirrorValue(a));

    Value set = Value.of(mirrors, Type.set(Type.ANY)).removeDuplicates();

    assertEquals(2, set.getElements().size());
  }
}
