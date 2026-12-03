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

package tools.vitruv.multimodelocl.typechecker;

import java.util.List;
import tools.vitruv.multimodelocl.MultiModelOCLParser;

/**
 * Type names in value position (#34, reification): a qualified class name {@code pkg::C} is the
 * type {@code C} only as the receiver of a classifier operation ({@code allInstances()}, {@code
 * allDirectInstances()}, {@code allIndirectInstances()}); anywhere else it is a value, the {@code
 * ecore::EClass} of {@code C} — e.g. {@code pkg::C.name}, {@code x.eClass() == pkg::C} or {@code
 * pkg::C.oclSubtypes()}. Shared by the type checker, the evaluator and the analyses.
 */
public final class TypeNames {

  private TypeNames() {}

  /**
   * Whether the qualified class name {@code ctx} ({@code pkg::C} and its navigation) denotes the
   * {@code EClass} of {@code C} as a value. It does not as the receiver of a classifier operation.
   *
   * @param ctx the qualified name
   * @return true if {@code pkg::C} is a value
   */
  public static boolean isClassValue(MultiModelOCLParser.PrefixedQualifiedContext ctx) {
    List<MultiModelOCLParser.NavigationChainCSContext> navigation = ctx.navigationChainCS();
    return navigation.isEmpty() || !isClassifierOperation(navigation.get(0));
  }

  private static boolean isClassifierOperation(MultiModelOCLParser.NavigationChainCSContext step) {
    if (!(step.navigationTargetCS() instanceof MultiModelOCLParser.OperationNavContext op)) {
      return false;
    }
    MultiModelOCLParser.OperationCallContext call = op.operationCall();
    if (call instanceof MultiModelOCLParser.CollectionOperationContext collection) {
      MultiModelOCLParser.CollectionOpCSContext operation = collection.collectionOpCS();
      return operation instanceof MultiModelOCLParser.AllInstancesOpContext
          || operation instanceof MultiModelOCLParser.AllDirectInstancesOpContext
          || operation instanceof MultiModelOCLParser.AllIndirectInstancesOpContext;
    }
    // misspelled calls of the classifier operations keep their dedicated errors
    if (call instanceof MultiModelOCLParser.NoArgOpWithArgsContext wrong) {
      return wrong.op.getText().startsWith("all");
    }
    if (call instanceof MultiModelOCLParser.OpMissingParensContext wrong) {
      return wrong.op.getText().startsWith("all");
    }
    return false;
  }
}
