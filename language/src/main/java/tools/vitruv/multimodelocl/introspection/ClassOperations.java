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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The operations on a class as a value ({@code c : ecore::EClass}) that complement linguistic
 * navigation (#34): {@code c.oclInstances()}, {@code c.oclSubtypes()} and {@code
 * c.oclAllSubtypes()}. Like the mirror operations they are no grammar keywords; this is the single
 * catalog for the type checker, the evaluator and editor support.
 *
 * <p>The class-level operations that need a type name ({@code T.allDirectInstances()}, {@code
 * T.allIndirectInstances()}, {@code o.oclIsIndirectKindOf(T)}) are grammar keywords instead, like
 * {@code allInstances()} and {@code oclIsKindOf}.
 */
public final class ClassOperations {

  /** Name of {@code c.oclInstances()}. */
  public static final String INSTANCES = "oclInstances";

  /**
   * Name of {@code x.oclType()}, as in plain OCL: the type of the value — the class of an object,
   * the {@code EEnum} of an enum value, the Ecore data type of a data value. Unlike the class
   * operations it is defined on any value, not on classes.
   */
  public static final String TYPE = "oclType";

  /** Name of {@code c.oclSubtypes()}. */
  public static final String SUBTYPES = "oclSubtypes";

  /** Name of {@code c.oclAllSubtypes()}. */
  public static final String ALL_SUBTYPES = "oclAllSubtypes";

  /**
   * A class operation.
   *
   * @param name the operation name
   * @param signature the signature as shown to users
   * @param description a one-line description
   */
  public record ClassOperation(String name, String signature, String description) {}

  private static final Map<String, ClassOperation> BY_NAME = new LinkedHashMap<>();

  static {
    add(
        INSTANCES,
        "ecore::EClass.oclInstances() → Set(ecore::EObject)",
        "all instances of the class (and of its subclasses), e.g. of a class computed with"
            + " introspect().eClass() or ecore::EClass.allInstances(); for an Ecore class the"
            + " elements of the registered metamodels");
    add(
        SUBTYPES,
        "ecore::EClass.oclSubtypes() → Set(ecore::EClass)",
        "the direct subclasses of the class in all registered metamodels");
    add(
        ALL_SUBTYPES,
        "ecore::EClass.oclAllSubtypes() → Set(ecore::EClass)",
        "the direct and indirect subclasses of the class in all registered metamodels (not the"
            + " class itself)");
  }

  private ClassOperations() {}

  private static void add(String name, String signature, String description) {
    BY_NAME.put(name, new ClassOperation(name, signature, description));
  }

  /**
   * Looks up a class operation.
   *
   * @param name the operation name
   * @return the operation, or empty
   */
  public static Optional<ClassOperation> lookup(String name) {
    return Optional.ofNullable(BY_NAME.get(name));
  }

  /**
   * Returns all class operations in declaration order.
   *
   * @return the operations
   */
  public static List<ClassOperation> all() {
    return List.copyOf(BY_NAME.values());
  }
}
