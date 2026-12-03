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

package tools.vitruv.multimodelocl.testsupport;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;

/**
 * The pre-state {@link LiveModel#edit} returns: a copy of the model taken before the edit. A
 * post-state object's counterpart is its copy; a copied object whose original was removed from the
 * model by the edit has no post-state counterpart (it was deleted); an object of neither state
 * (e.g. a metamodel element) is the same in both.
 */
final class CopiedPreState implements PreState {

  private final LiveModel preModel;
  private final Map<EObject, EObject> postToPre;
  private final Map<EObject, EObject> preToPost = new IdentityHashMap<>();
  private final LiveModel postModel;

  CopiedPreState(LiveModel preModel, Map<EObject, EObject> postToPre, LiveModel postModel) {
    this.preModel = preModel;
    this.postToPre = postToPre;
    this.postModel = postModel;
    postToPre.forEach((post, pre) -> preToPost.put(pre, post));
  }

  @Override
  public ModelAccess model() {
    return preModel;
  }

  @Override
  public Optional<EObject> preCounterpart(EObject postObject) {
    if (preToPost.containsKey(postObject)) {
      return Optional.of(postObject); // a pre-state object is its own counterpart
    }
    EObject pre = postToPre.get(postObject);
    if (pre != null) {
      return Optional.of(pre);
    }
    return postModel.contains(postObject) ? Optional.empty() : Optional.of(postObject);
  }

  @Override
  public Optional<EObject> postCounterpart(EObject preObject) {
    EObject post = preToPost.get(preObject);
    if (post == null) {
      return preModel.contains(preObject) ? Optional.empty() : Optional.of(preObject);
    }
    return postModel.contains(post) ? Optional.of(post) : Optional.empty();
  }
}
