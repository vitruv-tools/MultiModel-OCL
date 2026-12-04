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

import java.util.Objects;

/**
 * The type {@code Mirror(T)} of a mirror: a read-only view of a model element of type {@code T} on
 * the Ecore meta-level, created by {@code o.introspect()} and left again with {@code m.element()}.
 *
 * <p>Like a metaclass type, a mirror type is an element type with implicit singleton multiplicity;
 * collections of mirrors are ordinary collection types with a mirror element type. Mirrors live on
 * a different level than model elements: {@code Mirror(T)} neither conforms to {@code T} nor the
 * other way round. Between mirrors, conformance follows the mirrored types: {@code Mirror(S) ≤
 * Mirror(T)} iff {@code S ≤ T}.
 *
 * @see Type#mirror(Type)
 */
public final class MirrorType extends Type {

  private final Type mirroredType;

  MirrorType(Type mirroredType) {
    this.mirroredType = Objects.requireNonNull(mirroredType, "mirroredType");
  }

  @Override
  public Type getMirroredType() {
    return mirroredType;
  }

  @Override
  public boolean isExplicitCollectionType() {
    return true; // like metaclass types, a mirror is an implicit singleton (¡Mirror(T)!)
  }

  @Override
  public boolean isConformantTo(Type other) {
    if (other == ERROR || other == ANY) {
      return true;
    }
    if (other instanceof MirrorType otherMirror) {
      return mirroredType.isConformantTo(otherMirror.mirroredType);
    }
    // ¡Mirror(S)! conforms to Mirror(T) as well (bare types are implicit singletons)
    return other.isSingleton()
        && other.getElementType() instanceof MirrorType otherMirror
        && mirroredType.isConformantTo(otherMirror.mirroredType);
  }

  @Override
  public String getTypeName() {
    return "Mirror(" + mirroredType.getTypeName() + ")";
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    return obj instanceof MirrorType other && mirroredType.equals(other.mirroredType);
  }

  @Override
  public int hashCode() {
    return 31 * MirrorType.class.hashCode() + mirroredType.hashCode();
  }
}
