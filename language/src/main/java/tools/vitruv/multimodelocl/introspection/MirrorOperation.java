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

package tools.vitruv.multimodelocl.introspection;

import java.util.List;
import java.util.Objects;
import tools.vitruv.multimodelocl.types.Type;

/**
 * A side-effect-free {@code EObject} operation that may be called on a mirror ({@code
 * m.name(args)}), see {@link MirrorOperations}.
 *
 * @param name the operation name, the same as the {@code EObject} method, e.g. {@code "eClass"}
 * @param parameters the parameters, in order
 * @param resultType the result ctype for a single mirror receiver {@code Mirror(T) [1..1]}
 * @param description a one-line description for diagnostics and documentation
 * @param refinements more precise result types chosen by the static type of an argument, tried in
 *     order; {@code resultType} applies if none matches
 */
public record MirrorOperation(
    String name,
    List<Parameter> parameters,
    Type resultType,
    String description,
    List<Refinement> refinements) {

  /**
   * A parameter of a mirror operation.
   *
   * @param name the parameter name, e.g. {@code "feature"}
   * @param type the type an argument must conform to
   */
  public record Parameter(String name, Type type) {

    /** Creates a parameter; both components are required. */
    public Parameter {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(type, "type");
    }
  }

  /**
   * A more precise result type when the argument for parameter {@code parameterIndex} statically
   * conforms to {@code argumentType}, e.g. {@code eGet(f)} with {@code f : ecore::EReference}
   * always yields model elements. Sound because a static type is never wider than the runtime
   * value; a wider argument type simply falls back to the general result type.
   *
   * @param parameterIndex the index of the parameter whose argument type is inspected
   * @param argumentType the (member) type the argument must conform to
   * @param resultType the result type for a single mirror receiver in that case
   */
  public record Refinement(int parameterIndex, Type argumentType, Type resultType) {

    /** Creates a refinement; the types are required. */
    public Refinement {
      Objects.requireNonNull(argumentType, "argumentType");
      Objects.requireNonNull(resultType, "resultType");
    }
  }

  /** Creates an operation; {@code parameters} and {@code refinements} are copied. */
  public MirrorOperation {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(resultType, "resultType");
    parameters = List.copyOf(parameters);
    refinements = List.copyOf(refinements);
  }

  /**
   * Creates an operation without refinements.
   *
   * @param name the operation name
   * @param parameters the parameters, in order
   * @param resultType the result type
   * @param description a one-line description
   */
  public MirrorOperation(
      String name, List<Parameter> parameters, Type resultType, String description) {
    this(name, parameters, resultType, description, List.of());
  }

  /**
   * Returns the result type for the given (already checked) argument types: the first matching
   * refinement, or the general {@link #resultType()}.
   *
   * @param argumentTypes the static types of the arguments, one per parameter
   * @return the result type for a single mirror receiver
   */
  public Type resultTypeFor(List<Type> argumentTypes) {
    for (Refinement refinement : refinements) {
      int index = refinement.parameterIndex();
      if (index < argumentTypes.size()
          && memberType(argumentTypes.get(index)).isConformantTo(refinement.argumentType())) {
        return refinement.resultType();
      }
    }
    return resultType;
  }

  /** Unwraps singleton and optional types, e.g. {@code ?EReference?} to {@code EReference}. */
  private static Type memberType(Type type) {
    Type member = type;
    while (member.isExplicitCollectionType()
        && !member.isCollection()
        && member.getElementType() != member) {
      member = member.getElementType();
    }
    return member;
  }

  /**
   * Returns the signature as written in source, e.g. {@code eGet(feature :
   * ecore::EStructuralFeature)}.
   *
   * @return the signature without result type
   */
  public String signature() {
    StringBuilder sb = new StringBuilder(name).append('(');
    for (int i = 0; i < parameters.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      Parameter p = parameters.get(i);
      sb.append(p.name()).append(" : ").append(p.type().getTypeName());
    }
    return sb.append(')').toString();
  }
}
