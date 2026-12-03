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

package tools.vitruv.multimodelocl.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;

/**
 * The state of the models before an operation, for the standard OCL semantics of {@code pre} and
 * {@code post} blocks: {@code pre} blocks are evaluated against {@link #model()}, {@code post}
 * blocks against the current (post-state) models, where {@code @pre} reads the pre-state value of a
 * feature and {@code oclIsNew()} tells whether an object exists only in the post-state.
 *
 * <p>MultiModelOCL does not execute operations; the two states are given as two model snapshots. An
 * object of the post-state and its counterpart in the pre-state are the "same" object (see {@link
 * #preCounterpart} and {@link #postCounterpart}). Both snapshots must be instances of the same
 * metamodel packages, so that their objects share their {@code EClass}es.
 */
public interface PreState {

  /**
   * The pre-state models, against which {@code pre} blocks are evaluated.
   *
   * @return the pre-state model access
   */
  ModelAccess model();

  /**
   * The pre-state counterpart of a post-state object. A pre-state object itself (as {@code @pre}
   * returns it for an object that no longer exists) is its own counterpart, so that navigation can
   * continue through deleted objects.
   *
   * @param postObject an object of the post-state models, or of the pre-state models
   * @return its pre-state counterpart, or empty if the object did not exist before (it is new)
   */
  Optional<EObject> preCounterpart(EObject postObject);

  /**
   * The post-state counterpart of a pre-state object.
   *
   * @param preObject an object of the pre-state models
   * @return its post-state counterpart, or empty if the object no longer exists (it was deleted)
   */
  Optional<EObject> postCounterpart(EObject preObject);

  /**
   * Whether {@code postObject} was created by the operation, i.e. has no pre-state counterpart
   * ({@code oclIsNew()}).
   *
   * @param postObject an object of the post-state models
   * @return {@code true} if the object did not exist in the pre-state
   */
  default boolean isNew(EObject postObject) {
    return preCounterpart(postObject).isEmpty();
  }

  /**
   * Where an element is contained: its container and the containment reference that holds it.
   *
   * @param container the containing element
   * @param feature the containment reference of {@code container} that holds the element
   */
  record Containment(EObject container, EReference feature) {}

  /**
   * The non-null values {@code feature} had on {@code postObject} in the pre-state, in feature
   * order. Model objects among the values are given as their post-state counterparts; an object
   * that no longer exists is given as its pre-state object.
   *
   * @param postObject an object of the post-state models
   * @param feature a feature of the class of {@code postObject}
   * @return the pre-state values; empty if the object is new or the feature was unset
   */
  default List<Object> preStateValues(EObject postObject, EStructuralFeature feature) {
    Optional<EObject> pre = preCounterpart(postObject);
    if (pre.isEmpty()) {
      return List.of();
    }
    EObject preObject = pre.get();
    EStructuralFeature preFeature = preObject.eClass().getEStructuralFeature(feature.getName());
    if (preFeature == null) {
      return List.of();
    }
    Object raw = preObject.eGet(preFeature);
    List<Object> values = new ArrayList<>();
    if (preFeature.isMany()) {
      for (Object value : (List<?>) raw) {
        if (value != null) {
          values.add(toPostState(value));
        }
      }
    } else if (raw != null) {
      values.add(toPostState(raw));
    }
    return values;
  }

  /**
   * The pre-state container of {@code postObject} and the containment reference that held it.
   *
   * @param postObject an object of the post-state models
   * @return the pre-state containment, or empty if the object was a root or is new
   */
  default Optional<Containment> preStateContainment(EObject postObject) {
    Optional<EObject> pre = preCounterpart(postObject);
    if (pre.isEmpty() || pre.get().eContainer() == null) {
      return Optional.empty();
    }
    EObject preContainer = pre.get().eContainer();
    EObject container = postCounterpart(preContainer).orElse(preContainer);
    return Optional.of(new Containment(container, pre.get().eContainmentFeature()));
  }

  /**
   * Maps a pre-state value to the post-state: a model object to its post-state counterpart if it
   * still exists, every other value unchanged.
   *
   * @param preValue a value read from the pre-state models
   * @return the corresponding post-state value
   */
  default Object toPostState(Object preValue) {
    if (preValue instanceof EObject preObject) {
      return postCounterpart(preObject).orElse(preObject);
    }
    return preValue;
  }
}
