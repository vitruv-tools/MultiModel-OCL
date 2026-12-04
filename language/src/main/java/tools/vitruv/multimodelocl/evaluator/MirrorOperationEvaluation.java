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

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.evaluator.value.OCLElement;
import tools.vitruv.multimodelocl.evaluator.value.Value;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.model.PreState.Containment;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Runtime semantics of linguistic navigation (#32): {@code introspect()}, {@code element()} and the
 * whitelisted mirror operations of {@link MirrorOperations}, mapped to the EMF reflective API with
 * OCL♯ semantics instead of EMF semantics.
 *
 * <ul>
 *   <li>{@code null} becomes the empty collection; no EMF exception reaches the result (an element
 *       whose reading throws contributes nothing).
 *   <li>Results that are model elements are wrapped as mirrors ({@link OCLElement.MirrorValue});
 *       {@code eClass()} and {@code eContainingFeature()} return ordinary Ecore objects.
 *   <li>{@code eContents()} keeps the containment order, {@code eAllContents()} is pre-order.
 *   <li>{@code eGet(f)} flattens many-valued features and is empty for a feature that does not
 *       belong to the element's class. Its values are mirrors exactly when the type checker typed
 *       the result as mirrors (an {@code ecore::EReference} argument); otherwise they are plain
 *       values that the constraint casts with {@code oclAsType(T)}.
 * </ul>
 *
 * <p>Every operation is lifted over the receiver: it is applied to each element and the results are
 * concatenated (deduplicated if the static result type is unique), like property navigation. With
 * {@code preState} the operation reads the pre-state ({@code m.op()@pre}).
 */
final class MirrorOperationEvaluation {

  /** The whitelisted operations this class maps to EMF; checked against the whitelist in tests. */
  static final Set<String> MAPPED_OPERATIONS =
      Set.of(
          "eClass",
          "eContainer",
          "eContainingFeature",
          "eContents",
          "eAllContents",
          "eGet",
          "eIsSet",
          "eIsProxy",
          "eResource");

  private final OperationEvaluationContext context;

  /** The pre-state that {@code @pre} after a meta-level step reads. */
  private final PreState preState;

  /**
   * {@code eAllContents()} per element, current and pre-state: like {@code allInstances()} a finite
   * source that is materialized once per evaluation (the model does not change during it) and then
   * consumed by the lazy operations, see the package {@code evaluator.value}.
   */
  private final Map<EObject, List<OCLElement>> allContentsCache = new IdentityHashMap<>();

  private final Map<EObject, List<OCLElement>> preStateAllContentsCache = new IdentityHashMap<>();

  MirrorOperationEvaluation(OperationEvaluationContext context, PreState preState) {
    this.context = context;
    this.preState = preState;
  }

  /**
   * Whether {@code ctx} is a linguistic navigation call: {@code introspect()}, {@code element()} or
   * a whitelisted mirror operation.
   *
   * @param ctx the operation call, parsed as unknown operation
   * @return true if this class evaluates the call
   */
  static boolean handles(MultiModelOCLParser.UnknownOpCSContext ctx) {
    String name = ctx.opName.getText();
    return MirrorOperations.INTROSPECT.equals(name)
        || MirrorOperations.ELEMENT.equals(name)
        || MirrorOperations.isWhitelisted(name);
  }

  /**
   * Evaluates a linguistic navigation call on {@code receiver}.
   *
   * @param ctx the operation call (see {@link #handles})
   * @param receiver the receiver value
   * @param preState whether the call is directly followed by {@code @pre}
   * @return the result, typed with the static type the type checker recorded
   */
  Value evaluate(MultiModelOCLParser.UnknownOpCSContext ctx, Value receiver, boolean preState) {
    Type resultType = context.nodeType(ctx);
    if (resultType == null || resultType == Type.ERROR) {
      return Value.empty(Type.ERROR); // the type checker already reported the error
    }
    if (receiver == null) {
      return Value.empty(resultType);
    }
    String name = ctx.opName.getText();
    List<OCLElement> results = new ArrayList<>();
    if (MirrorOperations.INTROSPECT.equals(name)) {
      forEachInstance(receiver, instance -> results.add(new OCLElement.MirrorValue(instance)));
    } else if (MirrorOperations.ELEMENT.equals(name)) {
      forEachMirrored(receiver, mirrored -> results.add(new OCLElement.MetaclassValue(mirrored)));
    } else {
      List<EStructuralFeature> features = featureArguments(ctx);
      boolean mirrorResults = memberType(resultType).isMirrorType();
      forEachMirrored(
          receiver,
          mirrored -> apply(name, mirrored, features, mirrorResults, preState, results::add));
    }
    Value value = Value.of(results, resultType);
    return resultType.isUnique() ? value.removeDuplicates() : value;
  }

  /**
   * The opening {@code #} of the shorthand {@code x.#…#} (#33): {@code x.introspect()}.
   *
   * @param receiver the value of {@code x}
   * @param type the static type of {@code x.introspect()}
   * @return a mirror of every model element of the receiver
   */
  Value introspect(Value receiver, Type type) {
    if (receiver == null || type == null || type == Type.ERROR) {
      return Value.empty(Type.ERROR);
    }
    List<OCLElement> results = new ArrayList<>();
    forEachInstance(receiver, instance -> results.add(new OCLElement.MirrorValue(instance)));
    return Value.of(results, type);
  }

  /**
   * The closing {@code #} of the shorthand: {@code element()} if the type checker typed the end of
   * the chain as mirrors (element-wise), nothing otherwise — like the long form, decided by the
   * static type and not by the values (an {@code OclAny} end may hold mirrors among other values).
   *
   * @param end the value of the last step inside the shorthand
   * @param endType the static type of the last step inside the shorthand
   * @param type the static type of the whole shorthand
   * @return the value of the whole shorthand
   */
  Value closeShorthand(Value end, Type endType, Type type) {
    if (type == null || type == Type.ERROR || endType == null) {
      return Value.empty(Type.ERROR);
    }
    if (!memberType(endType).isMirrorType()) {
      return end; // an Ecore object or a plain value: the closing '#' adds nothing
    }
    List<OCLElement> results = new ArrayList<>();
    forEachMirrored(end, mirrored -> results.add(new OCLElement.MetaclassValue(mirrored)));
    Value value = Value.of(results, type);
    return type.isUnique() ? value.removeDuplicates() : value;
  }

  /**
   * Applies the whitelisted operation {@code name} to one mirrored element. A runtime exception
   * from EMF while reading this element (e.g. a derived feature or a broken proxy) yields no
   * results for it instead of reaching the constraint result.
   */
  private void apply(
      String name,
      EObject mirrored,
      List<EStructuralFeature> features,
      boolean mirrorResults,
      boolean preState,
      Consumer<OCLElement> results) {
    if (!MAPPED_OPERATIONS.contains(name)) {
      throw new IllegalStateException(
          "Mirror operation '" + name + "' has no runtime mapping, see MirrorOperations");
    }
    List<OCLElement> elementResults = new ArrayList<>();
    try {
      applyUnguarded(name, mirrored, features, mirrorResults, preState, elementResults::add);
    } catch (RuntimeException e) {
      return;
    }
    elementResults.forEach(results);
  }

  private void applyUnguarded(
      String name,
      EObject mirrored,
      List<EStructuralFeature> features,
      boolean mirrorResults,
      boolean preState,
      Consumer<OCLElement> results) {
    switch (name) {
      case "eClass" -> results.accept(new OCLElement.MetaclassValue(mirrored.eClass()));
      case "eContainer" ->
          containment(mirrored, preState)
              .ifPresent(c -> results.accept(new OCLElement.MirrorValue(c.container())));
      case "eContainingFeature" ->
          containment(mirrored, preState)
              .ifPresent(c -> results.accept(new OCLElement.MetaclassValue(c.feature())));
      case "eContents" -> contents(mirrored, preState).forEach(o -> results.accept(mirror(o)));
      case "eAllContents" -> allContentsOf(mirrored, preState).forEach(results);
      case "eGet" -> {
        for (EStructuralFeature feature : features) {
          for (Object value : featureValues(mirrored, feature, preState)) {
            results.accept(wrapFeatureValue(value, feature, mirrorResults));
          }
        }
      }
      case "eIsSet" -> {
        for (EStructuralFeature feature : features) {
          results.accept(new OCLElement.BoolValue(isSet(mirrored, feature, preState)));
        }
      }
      case "eIsProxy" -> results.accept(new OCLElement.BoolValue(mirrored.eIsProxy()));
      case "eResource" ->
          resourceUri(mirrored).ifPresent(uri -> results.accept(new OCLElement.StringValue(uri)));
      default -> {
        // unreachable: apply() only passes names of MAPPED_OPERATIONS
      }
    }
  }

  /** The URI of the resource holding {@code obj}, if it is in one that has a URI. */
  private static Optional<String> resourceUri(EObject obj) {
    return Optional.ofNullable(obj.eResource()).map(Resource::getURI).map(Object::toString);
  }

  // ==================== Containment ====================

  /** The current or pre-state container of {@code obj} and the reference that holds it. */
  private Optional<Containment> containment(EObject obj, boolean preState) {
    if (preState) {
      return this.preState.preStateContainment(obj);
    }
    EObject container = obj.eContainer();
    if (container == null) {
      return Optional.empty();
    }
    // eContainingFeature() may be a feature-map entry; eContainmentFeature() is the reference
    return Optional.of(new Containment(container, obj.eContainmentFeature()));
  }

  /** The directly contained elements of {@code obj}, in containment order. */
  private List<EObject> contents(EObject obj, boolean preState) {
    if (!preState) {
      return obj.eContents();
    }
    // like EObject.eContents(): derived containments only repeat or compute stored children
    List<EObject> contents = new ArrayList<>();
    for (EReference containment : obj.eClass().getEAllContainments()) {
      if (containment.isDerived()) {
        continue;
      }
      for (Object value : featureValues(obj, containment, true)) {
        if (value instanceof EObject child) {
          contents.add(child);
        }
      }
    }
    return contents;
  }

  /**
   * All transitively contained elements of {@code obj} in pre-order, as mirrors, materialized once
   * per evaluation.
   */
  private List<OCLElement> allContentsOf(EObject obj, boolean preState) {
    Map<EObject, List<OCLElement>> cache = preState ? preStateAllContentsCache : allContentsCache;
    // a failing read throws out of computeIfAbsent and so caches nothing
    return cache.computeIfAbsent(
        obj,
        key -> {
          List<OCLElement> contents = new ArrayList<>();
          allContents(key, preState, contents::add);
          return List.copyOf(contents);
        });
  }

  private void allContents(EObject obj, boolean preState, Consumer<OCLElement> results) {
    if (!preState) {
      Iterator<EObject> all = obj.eAllContents();
      all.forEachRemaining(o -> results.accept(mirror(o)));
      return;
    }
    Set<EObject> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    visited.add(obj);
    preStateAllContents(obj, visited, results);
  }

  /**
   * Pre-order walk over the reconstructed pre-state containment tree. {@code visited} guards
   * against a cycle that an incomplete or inconsistent change list could reconstruct.
   */
  private void preStateAllContents(
      EObject obj, Set<EObject> visited, Consumer<OCLElement> results) {
    for (EObject child : contents(obj, true)) {
      if (visited.add(child)) {
        results.accept(mirror(child));
        preStateAllContents(child, visited, results);
      }
    }
  }

  // ==================== eGet ====================

  /** The structural features denoted by the argument of {@code eGet(f)}. */
  private List<EStructuralFeature> featureArguments(MultiModelOCLParser.UnknownOpCSContext ctx) {
    List<EStructuralFeature> features = new ArrayList<>();
    if (ctx.args.size() != 1) {
      return features;
    }
    Value argument = context.evaluate(ctx.args.get(0));
    if (argument == null) {
      return features;
    }
    for (OCLElement element : argument.getElements()) {
      if (element.tryGetInstance() instanceof EStructuralFeature feature) {
        features.add(feature);
      }
    }
    return features;
  }

  /**
   * The non-null values of {@code feature} on {@code obj} (current or pre-state), flattened; empty
   * if the feature does not belong to the class of {@code obj} or EMF cannot read it.
   */
  private List<Object> featureValues(EObject obj, EStructuralFeature feature, boolean preState) {
    if (!obj.eClass().getEAllStructuralFeatures().contains(feature)) {
      return List.of(); // EMF would throw IllegalArgumentException
    }
    if (preState) {
      return this.preState.preStateValues(obj, feature);
    }
    Object current = obj.eGet(feature);
    List<Object> values = new ArrayList<>();
    if (feature.isMany()) {
      values.addAll((List<?>) current);
    } else {
      values.add(current);
    }
    values.removeIf(Objects::isNull);
    return values;
  }

  /**
   * Whether {@code feature} is set on {@code obj}: {@code EObject.eIsSet}, or in the pre-state
   * whether it held a value other than its default (a many-valued feature: any value). False for a
   * feature that does not belong to the class of {@code obj}.
   */
  private boolean isSet(EObject obj, EStructuralFeature feature, boolean preState) {
    if (!obj.eClass().getEAllStructuralFeatures().contains(feature)) {
      return false;
    }
    if (!preState) {
      return obj.eIsSet(feature);
    }
    List<Object> values = featureValues(obj, feature, true);
    if (feature.isMany()) {
      return !values.isEmpty();
    }
    return !values.isEmpty() && !Objects.equals(values.get(0), feature.getDefaultValue());
  }

  /** Wraps an {@code eGet} value: as mirror if the static result type says so, else plainly. */
  private static OCLElement wrapFeatureValue(
      Object value, EStructuralFeature feature, boolean mirrorResults) {
    if (mirrorResults && value instanceof EObject obj) {
      return mirror(obj);
    }
    return NavigationEvaluation.wrap(value, feature);
  }

  // ==================== Helpers ====================

  private static OCLElement mirror(EObject obj) {
    return new OCLElement.MirrorValue(obj);
  }

  /** Calls {@code action} for every model instance among the receiver's elements. */
  private static void forEachInstance(Value receiver, Consumer<EObject> action) {
    for (OCLElement element : receiver.getElements()) {
      EObject instance = element.tryGetInstance();
      if (instance != null) {
        action.accept(instance);
      }
    }
  }

  /** Calls {@code action} for the mirrored element of each mirror among the receiver's elements. */
  private static void forEachMirrored(Value receiver, Consumer<EObject> action) {
    for (OCLElement element : receiver.getElements()) {
      if (element instanceof OCLElement.MirrorValue(EObject mirrored)) {
        action.accept(mirrored);
      }
    }
  }

  /** Unwraps singleton, optional and collection types to their member type. */
  private static Type memberType(Type type) {
    Type member = type;
    while (member.isExplicitCollectionType() && member.getElementType() != member) {
      member = member.getElementType();
    }
    return member;
  }
}
