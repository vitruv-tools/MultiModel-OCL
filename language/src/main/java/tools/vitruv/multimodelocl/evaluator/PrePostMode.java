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

/**
 * Which constraint blocks one run of the {@link EvaluationVisitor} evaluates.
 *
 * <p>With a pre-state, a constraint is evaluated in two runs, as in OCL: {@code pre} blocks hold in
 * the state before the operation, {@code post} blocks (and invariants) in the state after it.
 * Without a pre-state, {@code pre} and {@code post} blocks cannot be evaluated meaningfully and are
 * reported as skipped.
 */
public enum PrePostMode {
  /**
   * No pre-state: invariants are evaluated, {@code pre}/{@code post} blocks skipped and reported.
   */
  SKIP,

  /**
   * The run against the post-state models: invariants and {@code post} blocks; {@code @pre} and
   * {@code oclIsNew()} refer to the pre-state.
   */
  POST_STATE,

  /** The run against the pre-state models: only {@code pre} blocks. */
  PRE_STATE
}
