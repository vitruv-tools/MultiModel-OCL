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
import java.util.List;
import java.util.Optional;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.evaluator.value.OCLElement;
import tools.vitruv.multimodelocl.evaluator.value.Value;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.model.PreState;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Runtime semantics of the constructs of a {@code post} block that refer to the pre-state: the
 * {@code @pre} read of a property and {@code oclIsNew()}. Extracted from {@link EvaluationVisitor}.
 */
final class PreStateEvaluation {

  private final OperationEvaluationContext context;

  /** The pre-state snapshot; {@link #UNCHANGED} if the run has none. */
  private final PreState preState;

  PreStateEvaluation(OperationEvaluationContext context, PreState preState) {
    this.context = context;
    this.preState = preState != null ? preState : UNCHANGED;
  }

  /** The pre-state of this run, never {@code null}. */
  PreState preState() {
    return preState;
  }

  /**
   * Pre-state counterpart of the live property navigation: reads each receiver element's feature
   * value as it was in the pre-state, for the {@code self.attr@pre} form. Model objects among the
   * values are their post-state counterparts (a deleted object stays its pre-state object).
   *
   * @param navCtx the property navigation node the {@code @pre} step is attached to
   * @param receiver the receiver value (must contain metaclass instances)
   * @return collection of pre-state property values from all receiver instances
   */
  Value preStateProperty(MultiModelOCLParser.PropertyNavContext navCtx, Value receiver) {
    String propertyName = navCtx.propertyAccess().propertyName.getText();
    Type resultType = context.nodeType(navCtx);
    Type finalType = resultType != null ? resultType : Type.set(Type.ANY);

    List<OCLElement> results = new ArrayList<>();
    for (OCLElement elem : receiver.getElements()) {
      EObject instance = elem.tryGetInstance();
      if (instance == null) {
        continue;
      }
      EStructuralFeature feature = instance.eClass().getEStructuralFeature(propertyName);
      if (feature == null) {
        continue;
      }
      for (Object value : preState.preStateValues(instance, feature)) {
        results.add(NavigationEvaluation.wrap(value, feature));
      }
    }
    return Value.of(results, finalType);
  }

  /**
   * Evaluates {@code oclIsNew()} for each receiver element: {@code true} iff the object exists in
   * the post-state but not in the pre-state.
   *
   * @param ctx the oclIsNew node
   * @return one Boolean per receiver element
   */
  Value isNew(MultiModelOCLParser.OclIsNewPredContext ctx) {
    List<OCLElement> results = new ArrayList<>();
    for (OCLElement elem : context.receiver().getElements()) {
      EObject instance = elem.tryGetInstance();
      results.add(new OCLElement.BoolValue(instance != null && preState.isNew(instance)));
    }
    Type resultType = context.nodeType(ctx);
    return Value.of(results, resultType != null ? resultType : Type.singleton(Type.BOOLEAN));
  }

  /**
   * The pre-state of a run without a pre-state snapshot: every object is its own counterpart, so
   * {@code @pre} reads the current value and no object is new.
   */
  private static final PreState UNCHANGED =
      new PreState() {
        @Override
        public ModelAccess model() {
          throw new IllegalStateException("no pre-state model");
        }

        @Override
        public Optional<EObject> preCounterpart(EObject postObject) {
          return Optional.of(postObject);
        }

        @Override
        public Optional<EObject> postCounterpart(EObject preObject) {
          return Optional.of(preObject);
        }
      };
}
