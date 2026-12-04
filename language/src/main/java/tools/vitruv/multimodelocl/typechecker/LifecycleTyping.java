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
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Type rules of the pre-state constructs that are only valid in {@code post} blocks (see {@link
 * ConstraintSectionKind}): the {@code @pre} postfix and {@code oclIsNew()}. Extracted from {@link
 * TypeCheckVisitor}, which delegates the corresponding {@code visit*} methods here.
 */
final class LifecycleTyping {

  private final OperationTypingContext context;

  LifecycleTyping(OperationTypingContext context) {
    this.context = context;
  }

  /**
   * Type checks the {@code @pre} postfix operator ({@code self.attr@pre}).
   *
   * <p>{@code @pre} is type-neutral: it doesn't change the type of the navigation step it follows,
   * only the state the value is read from (pre-state vs. post-state). Restrictions (both
   * deliberate, not grammar-enforced):
   *
   * <ul>
   *   <li>Only valid inside {@code post} blocks.
   *   <li>Must directly follow a property access — {@code self.attr@pre} is valid, bare {@code
   *       self@pre} is not, since there is no "old state" for a receiver that wasn't itself a
   *       navigated feature — or a meta-level navigation step (#31), e.g. {@code
   *       self.introspect().eContents()@pre}; the type stays the same, mirrors included.
   * </ul>
   *
   * @param ctx the navigation chain node whose {@code AT_PRE()} terminal is non-null
   * @return the unchanged receiver type, or Type.ERROR if misplaced
   */
  Type atPre(MultiModelOCLParser.NavigationChainCSContext ctx) {
    if (context.section() != ConstraintSectionKind.POST) {
      context.error(ctx.AT_PRE().getSymbol(), "'@pre' is only valid inside 'post' blocks");
      context.recordType(ctx, Type.ERROR);
      return Type.ERROR;
    }
    if (previousNavWasShorthand(ctx)) {
      context.error(
          ctx.AT_PRE().getSymbol(),
          "'@pre' cannot follow a '#…#' — write it inside, after the step whose pre-state is meant,"
              + " e.g. 'self.#eContainer()@pre#' or 'self.#eClass().name@pre#'");
      context.recordType(ctx, Type.ERROR);
      return Type.ERROR;
    }
    if (!previousNavWasPropertyAccess(ctx) && !previousNavWasMetaLevelStep(ctx)) {
      context.error(
          ctx.AT_PRE().getSymbol(),
          "'@pre' must directly follow a property access, e.g. 'self.attr@pre'");
      context.recordType(ctx, Type.ERROR);
      return Type.ERROR;
    }
    Type receiverType = context.receiver();
    context.recordType(ctx, receiverType);
    return receiverType;
  }

  /**
   * Type checks {@code oclIsNew()}: whether an object was created by the operation, i.e. exists in
   * the post-state but not in the pre-state.
   *
   * @param ctx The oclIsNew node
   * @return see {@link #checkReceiver}
   */
  Type isNew(MultiModelOCLParser.OclIsNewPredContext ctx) {
    Type resultType = checkReceiver(ctx, "oclIsNew()");
    context.recordType(ctx, resultType);
    return resultType;
  }

  /**
   * Validates the placement (post-only) and receiver type (must be an object type, singular or
   * collection) of {@code oclIsNew()}.
   *
   * @param ctx the predicate node, used for error positions
   * @param predName the predicate's display name, for error messages
   * @return {@code !Boolean!} for a singleton/bare receiver, a same-kind Boolean collection for a
   *     multi-valued receiver, or Type.ERROR if misplaced/mistyped
   */
  private Type checkReceiver(ParserRuleContext ctx, String predName) {
    if (context.section() != ConstraintSectionKind.POST) {
      context.error(ctx, "'" + predName + "' is only valid inside 'post' blocks");
      return Type.ERROR;
    }
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!elementType(receiverType).isMetaclassType()) {
      context.error(ctx, "'" + predName + "' requires an object receiver, got " + receiverType);
      return Type.ERROR;
    }
    if (receiverType.isCollection() && !receiverType.isSingleton()) {
      return Type.preserveCollectionKind(receiverType, Type.BOOLEAN);
    }
    return Type.singleton(Type.BOOLEAN);
  }

  /** The element type of a singleton, optional or collection receiver, else the type itself. */
  private static Type elementType(Type receiverType) {
    return (receiverType.isSingleton() || receiverType.isOptional() || receiverType.isCollection())
        ? receiverType.getElementType()
        : receiverType;
  }

  /**
   * Returns {@code true} if the navigation-chain step immediately before {@code ctx} is a plain
   * property access.
   */
  private static boolean previousNavWasPropertyAccess(
      MultiModelOCLParser.NavigationChainCSContext ctx) {
    return previousTarget(ctx) instanceof MultiModelOCLParser.PropertyNavContext;
  }

  /** Whether the step directly before {@code ctx} is a shorthand {@code #…#} (#33). */
  private static boolean previousNavWasShorthand(MultiModelOCLParser.NavigationChainCSContext ctx) {
    List<MultiModelOCLParser.NavigationChainCSContext> chain = enclosingNavigationChain(ctx);
    int idx = chain.indexOf(ctx);
    return idx > 0 && chain.get(idx - 1).metaNavigationCS() != null;
  }

  /**
   * The navigation target of the step directly before {@code ctx}, or {@code null} if there is none
   * (first step, or the previous step is no plain target, e.g. a {@code #…#} shorthand). Inside a
   * shorthand {@code #first.s1. … #} the step before {@code s1} is {@code first}.
   */
  private static MultiModelOCLParser.NavigationTargetCSContext previousTarget(
      MultiModelOCLParser.NavigationChainCSContext ctx) {
    List<MultiModelOCLParser.NavigationChainCSContext> chain = enclosingNavigationChain(ctx);
    int idx = chain.indexOf(ctx);
    if (idx > 0) {
      return chain.get(idx - 1).navigationTargetCS();
    }
    if (idx == 0 && ctx.getParent() instanceof MultiModelOCLParser.MetaNavigationCSContext meta) {
      return meta.first;
    }
    return null; // first step in the chain — no preceding property access
  }

  /**
   * Whether the step before {@code @pre} is a meta-level navigation (#31): {@code introspect()} or
   * a whitelisted mirror operation such as {@code eContainer()} or {@code eGet(f)}. Like a property
   * access, it reads model state, so its pre-state value is well defined. {@code element()} is
   * excluded: it only leaves the meta-level, like a bare {@code self@pre}.
   */
  private static boolean previousNavWasMetaLevelStep(
      MultiModelOCLParser.NavigationChainCSContext ctx) {
    if (!(previousTarget(ctx) instanceof MultiModelOCLParser.OperationNavContext op)
        || !(op.operationCall() instanceof MultiModelOCLParser.UnknownOperationContext call)) {
      return false;
    }
    String name = call.unknownOpCS().opName.getText();
    return MirrorOperations.INTROSPECT.equals(name) || MirrorOperations.isWhitelisted(name);
  }

  /**
   * Returns the enclosing {@code navigationChainCS} list that {@code navChainCtx} is an element of
   * — either a {@code primaryWithNav}'s or a {@code prefixedQualified}'s navigation chain.
   */
  private static List<MultiModelOCLParser.NavigationChainCSContext> enclosingNavigationChain(
      ParserRuleContext navChainCtx) {
    ParseTree parent = navChainCtx.getParent();
    if (parent instanceof MultiModelOCLParser.PrimaryWithNavContext p) {
      return p.navigationChainCS();
    }
    if (parent instanceof MultiModelOCLParser.PrefixedQualifiedContext p) {
      return p.navigationChainCS();
    }
    if (parent instanceof MultiModelOCLParser.MetaNavigationCSContext meta) {
      return meta.steps; // the steps after the first one inside '#…#' (#33)
    }
    return List.of();
  }
}
