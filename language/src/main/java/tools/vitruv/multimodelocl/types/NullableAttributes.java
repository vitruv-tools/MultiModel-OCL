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

import java.util.Set;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EEnum;

/** Whether EMF can return {@code null} for a single-valued attribute. */
public final class NullableAttributes {

  /** Primitive Java types: EMF never returns {@code null} for an attribute of such a type. */
  private static final Set<String> PRIMITIVES =
      Set.of("int", "long", "short", "byte", "char", "boolean", "float", "double");

  private NullableAttributes() {}

  /**
   * Whether EMF may return {@code null} for the unset single-valued attribute {@code attribute}:
   * not for a primitive data type ({@code EInt}, {@code EBoolean}, …), an enum (EMF returns its
   * first literal) or an explicit default value, but for every object type ({@code EString}, {@code
   * EIntegerObject}, {@code EDate}, …) without default.
   *
   * @param attribute a single-valued attribute
   * @return {@code true} if reading it can yield {@code null}
   */
  public static boolean mayBeNull(EAttribute attribute) {
    if (attribute.getEType() instanceof EEnum
        || attribute.getDefaultValueLiteral() != null
        || PRIMITIVES.contains(attribute.getEType().getInstanceClassName())) {
      return false;
    }
    Class<?> instanceClass = attribute.getEType().getInstanceClass();
    return instanceClass == null || !instanceClass.isPrimitive();
  }

  /**
   * Whether EMF can never return {@code null} for the single-valued attribute {@code attribute},
   * not even after it was explicitly set: a primitive data type ({@code EInt}, {@code EBoolean}, …)
   * or an enum with at least one literal. Stricter than {@code !mayBeNull}: an object type with a
   * default value can still be set to {@code null}.
   *
   * @param attribute a single-valued attribute
   * @return {@code true} if reading it always yields a value
   */
  public static boolean isNeverNull(EAttribute attribute) {
    if (attribute.getEType() instanceof EEnum eEnum) {
      return !eEnum.getELiterals().isEmpty();
    }
    if (PRIMITIVES.contains(attribute.getEType().getInstanceClassName())) {
      return true;
    }
    Class<?> instanceClass = attribute.getEType().getInstanceClass();
    return instanceClass != null && instanceClass.isPrimitive();
  }
}
