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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.eclipse.emf.ecore.EcorePackage;
import tools.vitruv.multimodelocl.introspection.MirrorOperation.Parameter;
import tools.vitruv.multimodelocl.introspection.MirrorOperation.Refinement;
import tools.vitruv.multimodelocl.types.Type;

/**
 * The whitelist of operations available on a mirror {@code Mirror(T)}, plus the names of the
 * operations that enter ({@value #INTROSPECT}) and leave ({@value #ELEMENT}) the meta-level.
 *
 * <p>Only side-effect-free {@code EObject} operations are listed: VitruviusOCL introspects, it
 * never intercedes, so e.g. {@code eSet} is deliberately absent. Results that are model elements
 * are again mirrors ({@code Mirror(ecore::EObject)}); results that are Ecore objects ({@code
 * eClass()}, {@code eContainingFeature()}) are ordinary metaclass-typed values.
 *
 * <p>This is the single catalog for the type checker, the evaluator and editor support; adding an
 * operation means adding one entry here (and its runtime mapping in the evaluator).
 */
public final class MirrorOperations {

  /** Name of the operation that enters the meta-level: {@code o.introspect()}. */
  public static final String INTROSPECT = "introspect";

  /** Name of the operation that leaves the meta-level: {@code m.element()}. */
  public static final String ELEMENT = "element";

  private static final Type MIRROR_OF_EOBJECT =
      Type.mirror(Type.metaclassType(EcorePackage.Literals.EOBJECT));

  private static final Map<String, MirrorOperation> BY_NAME = new LinkedHashMap<>();

  /**
   * Operations allowed on values of statically unknown type ({@code Type.UNKNOWN}, the result of
   * {@code eGet(f)}) without a cast: the cast and type tests, which resolve the type, plus
   * operations that do not depend on it. Iterator bodies stay guarded by the type checker, since
   * the iterator variable is unknown as well.
   */
  private static final List<String> TYPE_INDEPENDENT_OPERATIONS =
      List.of(
          "oclAsType",
          "oclIsKindOf",
          "oclIsTypeOf",
          "size",
          "isEmpty",
          "notEmpty",
          "select",
          "reject",
          "exists",
          "forAll",
          "any",
          "one");

  static {
    add("eClass", Type.metaclassType(EcorePackage.Literals.ECLASS), "the class of the element");
    add("eContainer", Type.optional(MIRROR_OF_EOBJECT), "the containing element, if any");
    add("eContents", Type.orderedSet(MIRROR_OF_EOBJECT), "the directly contained elements");
    add(
        "eAllContents",
        Type.orderedSet(MIRROR_OF_EOBJECT),
        "all transitively contained elements, in pre-order");
    add(
        "eContainingFeature",
        Type.optional(Type.metaclassType(EcorePackage.Literals.ESTRUCTURAL_FEATURE)),
        "the feature of the container that holds the element, if any");
    // eGet: in general the type depends on the runtime feature (data values for an EAttribute,
    // model elements for an EReference), so the result must be cast. If the feature is statically
    // an EReference, its values are always EObjects (an EReference's type is an EClass): they are
    // returned as mirrors and need no cast.
    BY_NAME.put(
        "eGet",
        new MirrorOperation(
            "eGet",
            List.of(
                new Parameter(
                    "feature", Type.metaclassType(EcorePackage.Literals.ESTRUCTURAL_FEATURE))),
            Type.bag(Type.UNKNOWN),
            "the value of a structural feature — for an unset feature its default value, so"
                + " use eIsSet(f) to tell 'not set' from 'set to the default'; its type depends"
                + " on the feature and is only known"
                + " at runtime, so it must be cast with oclAsType(T) before any type-dependent"
                + " use — unless the feature is statically an ecore::EReference",
            List.of(
                new Refinement(
                    0,
                    Type.metaclassType(EcorePackage.Literals.EREFERENCE),
                    Type.bag(MIRROR_OF_EOBJECT)))));
    add(
        "eIsSet",
        Type.BOOLEAN,
        "whether the structural feature is set — eGet(f) returns the default value for an unset"
            + " feature, so 'not set' and 'set to the default' differ only here; false for a"
            + " feature that does not belong to the element's class",
        new Parameter("feature", Type.metaclassType(EcorePackage.Literals.ESTRUCTURAL_FEATURE)));
    add(
        "eIsProxy",
        Type.BOOLEAN,
        "whether the element is an unresolved proxy — it then looks like an element of its class"
            + " with empty features");
    add(
        "eResource",
        Type.optional(Type.STRING),
        "the URI of the resource (model file) that holds the element; empty if it is in none");
  }

  private MirrorOperations() {}

  private static void add(
      String name, Type resultType, String description, Parameter... parameters) {
    BY_NAME.put(name, new MirrorOperation(name, List.of(parameters), resultType, description));
  }

  /**
   * Looks up a whitelisted mirror operation.
   *
   * @param name the operation name
   * @return the operation, or empty if {@code name} is not whitelisted
   */
  public static Optional<MirrorOperation> lookup(String name) {
    return Optional.ofNullable(BY_NAME.get(name));
  }

  /**
   * Whether {@code name} is a whitelisted mirror operation.
   *
   * @param name the operation name
   * @return true if the operation may be called on a mirror
   */
  public static boolean isWhitelisted(String name) {
    return BY_NAME.containsKey(name);
  }

  /**
   * Returns all whitelisted operations in declaration order.
   *
   * @return an unmodifiable list of the operations
   */
  public static List<MirrorOperation> all() {
    return Collections.unmodifiableList(new ArrayList<>(BY_NAME.values()));
  }

  /**
   * Returns the operations that may be called on {@code eGet(f)} results without a cast.
   *
   * @return an unmodifiable list of operation names
   */
  public static List<String> typeIndependentOperations() {
    return TYPE_INDEPENDENT_OPERATIONS;
  }

  /**
   * Returns the names of all operations callable on a mirror: the whitelist plus {@value #ELEMENT}.
   *
   * @return an unmodifiable list of names
   */
  public static List<String> mirrorOperationNames() {
    List<String> names = new ArrayList<>(BY_NAME.keySet());
    names.add(ELEMENT);
    return Collections.unmodifiableList(names);
  }
}
