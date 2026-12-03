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

package tools.vitruv.multimodelocl.adapter.emf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;

/**
 * A {@link PreState} given by two loaded model snapshots: the pre-state and the post-state.
 *
 * <p>Objects are matched in two steps:
 *
 * <ol>
 *   <li><b>Resources</b> are matched by file name ({@code mission.spacemission} in the pre-state
 *       folder matches {@code mission.spacemission} in the post-state folder). Resources left over
 *       on both sides are matched if their root objects are the only ones of their metamodel
 *       package on each side.
 *   <li><b>Objects</b> within matched resources are matched by their URI fragment, which is the
 *       object's ID if its class has an ID attribute or the model uses {@code xmi:id}s, and its
 *       containment path (e.g. {@code //@spacecraft.0}) otherwise. An object only matches an object
 *       of the same class.
 * </ol>
 *
 * <p>Path fragments shift when an element is inserted before another one in a list, so models with
 * IDs are matched more reliably. An unmatched post-state object counts as new ({@code oclIsNew()}),
 * an unmatched pre-state object as deleted. Objects of neither snapshot, such as the elements of
 * the metamodels both states share, are the same in both states.
 */
public final class SnapshotPreState implements PreState {

  private final ModelAccess preModel;
  private final Map<EObject, EObject> postToPre = new IdentityHashMap<>();
  private final Map<EObject, EObject> preToPost = new IdentityHashMap<>();
  private final Set<EObject> preObjects = Collections.newSetFromMap(new IdentityHashMap<>());
  private final Set<EObject> postObjects = Collections.newSetFromMap(new IdentityHashMap<>());

  private SnapshotPreState(ModelAccess preModel) {
    this.preModel = preModel;
  }

  /**
   * Matches the objects of two loaded snapshots of the same models.
   *
   * @param post the post-state (current) models
   * @param pre the pre-state models, loaded with the same metamodel packages (see {@link
   *     MetamodelWrapper#newStateWithSameMetamodels()})
   * @return the matched pre-state
   */
  public static SnapshotPreState match(MetamodelWrapper post, MetamodelWrapper pre) {
    SnapshotPreState state = new SnapshotPreState(pre);
    Map<String, Resource> postResources = resourcesByName(post.getContextObjects());
    Map<String, Resource> preResources = resourcesByName(pre.getContextObjects());
    for (Resource preResource : preResources.values()) {
      preResource.getAllContents().forEachRemaining(state.preObjects::add);
    }
    for (Resource postResource : postResources.values()) {
      postResource.getAllContents().forEachRemaining(state.postObjects::add);
    }

    Iterator<Map.Entry<String, Resource>> it = preResources.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<String, Resource> entry = it.next();
      Resource postResource = postResources.remove(entry.getKey());
      if (postResource != null) {
        state.matchContents(entry.getValue(), postResource);
        it.remove();
      }
    }
    state.matchLeftoversByPackage(preResources.values(), postResources.values());
    return state;
  }

  @Override
  public ModelAccess model() {
    return preModel;
  }

  @Override
  public Optional<EObject> preCounterpart(EObject postObject) {
    EObject pre = postToPre.get(postObject);
    if (pre != null) {
      return Optional.of(pre);
    }
    // a pre-state object is its own counterpart, an unmatched post-state object is new, an object
    // of neither snapshot (e.g. a shared metamodel element) is the same in both states
    return postObjects.contains(postObject) ? Optional.empty() : Optional.of(postObject);
  }

  @Override
  public Optional<EObject> postCounterpart(EObject preObject) {
    EObject post = preToPost.get(preObject);
    if (post != null) {
      return Optional.of(post);
    }
    // an unmatched pre-state object was deleted; an object of neither snapshot is shared
    return preObjects.contains(preObject) ? Optional.empty() : Optional.of(preObject);
  }

  /** The resources of the given root objects, by file name, in load order. */
  private static Map<String, Resource> resourcesByName(List<EObject> roots) {
    Map<String, Resource> byName = new LinkedHashMap<>();
    for (EObject root : roots) {
      Resource resource = root.eResource();
      if (resource != null && resource.getURI() != null) {
        byName.putIfAbsent(resource.getURI().lastSegment(), resource);
      }
    }
    return byName;
  }

  /**
   * Pairs leftover resources whose roots belong to a metamodel package that has exactly one
   * leftover resource on each side.
   */
  private void matchLeftoversByPackage(
      Iterable<Resource> preLeftovers, Iterable<Resource> postLeftovers) {
    Map<String, List<Resource>> preByPackage = byRootPackage(preLeftovers);
    Map<String, List<Resource>> postByPackage = byRootPackage(postLeftovers);
    preByPackage.forEach(
        (nsUri, preList) -> {
          List<Resource> postList = postByPackage.get(nsUri);
          if (preList.size() == 1 && postList != null && postList.size() == 1) {
            matchContents(preList.get(0), postList.get(0));
          }
        });
  }

  private static Map<String, List<Resource>> byRootPackage(Iterable<Resource> resources) {
    Map<String, List<Resource>> byPackage = new LinkedHashMap<>();
    for (Resource resource : resources) {
      if (resource.getContents().isEmpty()) {
        continue;
      }
      EObject root = resource.getContents().get(0);
      String nsUri = root.eClass().getEPackage().getNsURI();
      byPackage.computeIfAbsent(nsUri, k -> new ArrayList<>()).add(resource);
    }
    return byPackage;
  }

  /** Matches the objects of two resources by URI fragment and class. */
  private void matchContents(Resource preResource, Resource postResource) {
    Iterator<EObject> all = preResource.getAllContents();
    while (all.hasNext()) {
      EObject preObject = all.next();
      String fragment = preResource.getURIFragment(preObject);
      EObject postObject = lookup(postResource, fragment);
      if (postObject != null
          && postObject.eClass() == preObject.eClass()
          && !postToPre.containsKey(postObject)) {
        postToPre.put(postObject, preObject);
        preToPost.put(preObject, postObject);
      }
    }
  }

  private static EObject lookup(Resource resource, String fragment) {
    try {
      return resource.getEObject(fragment);
    } catch (RuntimeException e) {
      return null; // a malformed or out-of-range path fragment: no counterpart
    }
  }
}
