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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.antlr.v4.runtime.Token;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.introspection.MirrorOperation;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Type rules of linguistic navigation (issue #31): entering the Ecore meta-level with {@code
 * o.introspect()}, the whitelisted {@code EObject} operations on a mirror (see {@link
 * MirrorOperations}) and leaving it with {@code m.element()}.
 *
 * <p>All three parse as {@code unknownOpCS}; {@link TypeCheckVisitor#visitUnknownOpCS} asks {@link
 * #check} first and only reports an unknown operation if this class does not take the call.
 *
 * <p>Receivers are lifted like property navigation: for {@code T} or {@code ¡T!} the rule applies
 * directly, an optional {@code ?T?} receiver makes the result optional, and a collection receiver
 * maps the operation element-wise (implicit collect), combining the receiver's and the result's
 * ordered/unique flags as in {@link TypeCheckVisitor} property access.
 */
final class MirrorOperationTyping {

  private final OperationTypingContext context;

  MirrorOperationTyping(OperationTypingContext context) {
    this.context = context;
  }

  /**
   * Whether values of {@code type} are mirrors: {@code Mirror(T)}, or a singleton, optional or
   * collection of mirrors.
   *
   * @param type the type to inspect
   * @return true if the member type of {@code type} is a mirror type
   */
  static boolean isMirrorValued(Type type) {
    return type != null && memberType(type).isMirrorType();
  }

  /**
   * Reports a navigation step on a value of statically unknown type that depends on its type, e.g.
   * {@code m.eGet(f).name} or {@code m.eGet(f).sum()}: the user must state the expected type with
   * {@code oclAsType(T)} first.
   *
   * @param target the navigation step ({@code @pre} is never passed here)
   * @return true if the step was rejected and an error was reported
   */
  boolean rejectsUseOfUnknown(MultiModelOCLParser.NavigationTargetCSContext target) {
    String step = target.getStart().getText();
    boolean isOperation = target instanceof MultiModelOCLParser.OperationNavContext;
    if (isOperation && MirrorOperations.typeIndependentOperations().contains(step)) {
      return false;
    }
    return rejectsUseOfUnknown(target.getStart(), isOperation ? step + "()" : step);
  }

  /**
   * Reports the shorthand {@code #…#} (#33) on a value of statically unknown type, like its long
   * form {@code introspect()}.
   *
   * @param meta the shorthand
   * @return true if the shorthand was rejected and an error was reported
   */
  boolean rejectsUseOfUnknown(MultiModelOCLParser.MetaNavigationCSContext meta) {
    return rejectsUseOfUnknown(meta.open, "#…#");
  }

  private boolean rejectsUseOfUnknown(Token at, String step) {
    Type receiver = context.receiver();
    if (receiver == null || !receiver.isUnknownValued()) {
      return false;
    }
    context.error(
        at,
        "Cannot use '"
            + step
            + "' on "
            + receiver
            + ": the type of eGet() results is only known at runtime — state the expected type"
            + " with oclAsType(T) first, e.g. 'm.eGet(f).oclAsType(String)' or"
            + " 'm.eGet(f).oclAsType(ecore::EObject)'");
    return true;
  }

  /**
   * Type checks the call if it belongs to linguistic navigation.
   *
   * @param ctx the operation call, parsed as unknown operation
   * @return the result type, or empty if the call is not a mirror-related operation (the caller
   *     then reports an unknown operation); argument expressions are only checked when non-empty
   */
  Optional<Type> check(MultiModelOCLParser.UnknownOpCSContext ctx) {
    String name = ctx.opName.getText();
    Type receiver = context.receiver();
    boolean onMirror = isMirrorValued(receiver);
    boolean metaOperation = MirrorOperations.isWhitelisted(name);

    if (!MirrorOperations.INTROSPECT.equals(name)
        && !MirrorOperations.ELEMENT.equals(name)
        && !onMirror
        && !metaOperation) {
      return Optional.empty(); // an ordinary unknown operation
    }

    List<Type> argumentTypes = typeArguments(ctx);
    Type result;
    if (receiver == null || receiver == Type.ERROR) {
      result = Type.ERROR; // already reported upstream
    } else if (MirrorOperations.INTROSPECT.equals(name)) {
      result = introspect(ctx, receiver, argumentTypes);
    } else if (MirrorOperations.ELEMENT.equals(name)) {
      result = element(ctx, receiver, argumentTypes);
    } else if (!onMirror) {
      result = metaOperationOnModelElement(ctx, receiver);
    } else {
      result = mirrorOperation(ctx, receiver, argumentTypes);
    }
    context.recordType(ctx, result);
    return Optional.of(result);
  }

  // ==================== introspect() / element() ====================

  /** {@code o.introspect()}: {@code T → Mirror(T)}, lifted over the receiver's multiplicity. */
  private Type introspect(
      MultiModelOCLParser.UnknownOpCSContext ctx, Type receiver, List<Type> argumentTypes) {
    if (!checkArgumentCount(ctx, MirrorOperations.INTROSPECT, 0, argumentTypes)) {
      return Type.ERROR;
    }
    return introspectType(ctx.opName, "introspect()", receiver);
  }

  /** {@code T → Mirror(T)} lifted over {@code receiver}, or an error at {@code at}. */
  private Type introspectType(Token at, String what, Type receiver) {
    Type member = memberType(receiver);
    if (member == Type.ERROR) {
      return Type.ERROR;
    }
    if (!member.isMetaclassType()) {
      String detail =
          member.isMirrorType()
              ? " (the receiver already is a mirror)"
              : " (only model elements have an Ecore meta-level)";
      context.error(at, what + " requires a model element receiver, got " + receiver + detail);
      return Type.ERROR;
    }
    return mapMember(receiver, Type::mirror);
  }

  // ==================== Shorthand #…# (#33) ====================

  /**
   * The type at the opening {@code #} of {@code x.#…#}: that of {@code x.introspect()}.
   *
   * @param meta the shorthand
   * @param receiver the type of {@code x}
   * @return the mirror type, or {@link Type#ERROR} after reporting at the opening {@code #}
   */
  Type openShorthand(MultiModelOCLParser.MetaNavigationCSContext meta, Type receiver) {
    return introspectType(meta.open, "'#…#' (introspect())", receiver);
  }

  /**
   * The type at the closing {@code #}: {@code end} with {@code element()} applied if it holds
   * mirrors (element-wise for collections), else {@code end} unchanged — the shorthand adds nothing
   * after an Ecore object or a plain value.
   *
   * @param end the type of the last step inside the shorthand
   * @return the type of the whole shorthand
   */
  static Type closeShorthand(Type end) {
    return isMirrorValued(end) ? mapMember(end, Type::getMirroredType) : end;
  }

  /** {@code m.element()}: {@code Mirror(T) → T}, lifted over the receiver's multiplicity. */
  private Type element(
      MultiModelOCLParser.UnknownOpCSContext ctx, Type receiver, List<Type> argumentTypes) {
    if (!checkArgumentCount(ctx, MirrorOperations.ELEMENT, 0, argumentTypes)) {
      return Type.ERROR;
    }
    Type member = memberType(receiver);
    if (member == Type.ERROR) {
      return Type.ERROR;
    }
    if (!member.isMirrorType()) {
      context.error(
          ctx.opName,
          "element() is only defined on Mirror(T), got "
              + receiver
              + " — use introspect() to obtain a mirror first");
      return Type.ERROR;
    }
    return mapMember(receiver, Type::getMirroredType);
  }

  // ==================== Whitelisted operations ====================

  /** A whitelisted operation on a mirror receiver, or an error for any other operation. */
  private Type mirrorOperation(
      MultiModelOCLParser.UnknownOpCSContext ctx, Type receiver, List<Type> argumentTypes) {
    String name = ctx.opName.getText();
    Optional<MirrorOperation> operation = MirrorOperations.lookup(name);
    if (operation.isEmpty()) {
      List<String> available = MirrorOperations.mirrorOperationNames();
      String close = SuggestionProvider.closeMatch(name, available);
      context.error(
          ctx.opName,
          "Operation '"
              + name
              + "' is not available on "
              + receiver
              + (close != null ? " — did you mean '" + close + "'?" : "")
              + ": mirrors are read-only and offer only "
              + String.join(", ", available),
          close);
      return Type.ERROR;
    }
    MirrorOperation op = operation.get();
    if (!checkArguments(ctx, op, argumentTypes)) {
      return Type.ERROR;
    }
    return liftResult(receiver, op.resultTypeFor(argumentTypes));
  }

  /** A whitelisted name called on a model element instead of a mirror, e.g. {@code x.eClass()}. */
  private Type metaOperationOnModelElement(
      MultiModelOCLParser.UnknownOpCSContext ctx, Type receiver) {
    String name = ctx.opName.getText();
    context.error(
        ctx.opName,
        "'"
            + name
            + "' is a meta-level operation and is only available on a mirror, got "
            + receiver
            + " — call introspect() first, e.g. 'x.introspect()."
            + name
            + "(…)'",
        "introspect()." + name);
    return Type.ERROR;
  }

  /** Checks argument count and conformance against the operation's parameters. */
  private boolean checkArguments(
      MultiModelOCLParser.UnknownOpCSContext ctx, MirrorOperation op, List<Type> argumentTypes) {
    if (!checkArgumentCount(ctx, op.name(), op.parameters().size(), argumentTypes)) {
      return false;
    }
    boolean ok = true;
    for (int i = 0; i < argumentTypes.size(); i++) {
      Type argument = argumentTypes.get(i);
      MirrorOperation.Parameter parameter = op.parameters().get(i);
      if (argument != Type.ERROR && !conformsToParameter(argument, parameter.type())) {
        context.error(
            ctx.args.get(i),
            "Argument '"
                + parameter.name()
                + "' of "
                + op.signature()
                + " must be "
                + parameter.type()
                + ", got "
                + argument);
        ok = false;
      }
    }
    return ok;
  }

  private boolean checkArgumentCount(
      MultiModelOCLParser.UnknownOpCSContext ctx, String name, int expected, List<Type> arguments) {
    if (arguments.size() == expected) {
      return true;
    }
    context.error(
        ctx.opName,
        name
            + "() expects "
            + expected
            + (expected == 1 ? " argument" : " arguments")
            + ", got "
            + arguments.size());
    return false;
  }

  /** A single value is expected: bare, singleton or optional arguments are accepted. */
  private static boolean conformsToParameter(Type argument, Type parameter) {
    if (argument.isCollection()) {
      return false;
    }
    return argument.isConformantTo(parameter) || Type.conformsWithUnwrapping(argument, parameter);
  }

  /** Type checks the argument expressions of the call. */
  private List<Type> typeArguments(MultiModelOCLParser.UnknownOpCSContext ctx) {
    List<Type> types = new ArrayList<>();
    for (MultiModelOCLParser.ExpCSContext argument : ctx.args) {
      types.add(context.check(argument));
    }
    return types;
  }

  // ==================== Lifting over the receiver ====================

  /**
   * Applies {@code mapping} to the member type of {@code receiver}, keeping the receiver's shape:
   * bare/singleton → bare, optional → optional, collection → same collection kind.
   */
  private static Type mapMember(Type receiver, UnaryOperator<Type> mapping) {
    Type mapped = mapping.apply(memberType(receiver));
    if (receiver.isCollection()) {
      return Type.preserveCollectionKind(receiver, mapped);
    }
    if (receiver.isOptional()) {
      return Type.optional(mapped);
    }
    return mapped;
  }

  /**
   * The result of an operation with result {@code result} (for a single mirror) called on {@code
   * receiver}: unchanged for a single mirror, optional for an optional receiver, and an implicit
   * collect for a collection receiver.
   */
  private static Type liftResult(Type receiver, Type result) {
    if (receiver.isCollection()) {
      boolean ordered = receiver.isOrdered() || (result.isCollection() && result.isOrdered());
      boolean unique = receiver.isUnique() && (!result.isCollection() || result.isUnique());
      return Type.collectionKindFor(unique, ordered, result.getElementType());
    }
    if (receiver.isOptional() && !result.isCollection()) {
      return Type.optional(result.getElementType());
    }
    return result;
  }

  /** The member type of {@code type}: unwraps singleton, optional and collection types. */
  private static Type memberType(Type type) {
    Type member = type;
    while (member.isExplicitCollectionType() && member.getElementType() != member) {
      member = member.getElementType();
    }
    return member;
  }
}
