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

import org.antlr.v4.runtime.ParserRuleContext;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.types.Type;
import tools.vitruv.multimodelocl.types.TypeResolver;

/**
 * Type rules of the String operations ({@code concat}, {@code substring}, {@code matches}, ...).
 * Extracted from {@link TypeCheckVisitor}, which delegates the corresponding {@code visit*Op}
 * methods here.
 *
 * <p>A receiver or argument may be optional ({@code ¿String?}, e.g. an unset {@code EString}
 * attribute): the result is then optional too ({@code ¿R?}) and empty when an operand is empty.
 * Operations with a collection result ({@code characters}, {@code tokenize}) keep their type.
 */
final class StringOperationTyping {

  private final OperationTypingContext context;

  StringOperationTyping(OperationTypingContext context) {
    this.context = context;
  }

  /**
   * Type checks string operations (concat, substring, toUpper, etc.).
   *
   * <p>All validate String receiver and appropriate argument types.
   */
  Type concat(MultiModelOCLParser.ConcatOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    Type argType = context.check(ctx.arg);

    if (!isString(receiverType)) {
      context.error(ctx, "concat requires String receiver");
      return Type.ERROR;
    }

    if (!isString(argType)) {
      context.error(ctx, "concat argument must be String");
    }

    return recordResult(ctx, Type.STRING, receiverType, argType);
  }

  /**
   * Type-checks the {@code length()} operation on a String receiver.
   *
   * <p>Verifies that the receiver type is conformant to {@link Type#STRING}, then registers and
   * returns {@link Type#INTEGER} as the result type.
   *
   * @param ctx the parse tree node for the {@code length()} operation
   * @return {@link Type#INTEGER}; or {@link Type#ERROR} if the receiver is not conformant to {@code
   *     STRING}
   */
  Type length(MultiModelOCLParser.LengthOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!isString(receiverType)) {
      context.error(ctx, "'length' requires String receiver");
      return Type.ERROR;
    }
    return recordResult(ctx, Type.INTEGER, receiverType);
  }

  /**
   * Visits a 'substring' operation node in the AST.
   *
   * <p>This operation extracts a substring from a String receiver using start and end indices.
   *
   * <p>Steps:
   *
   * <ul>
   *   <li>Check that the receiver is of type {@link Type#STRING}.
   *   <li>Visit and check that both start and end indices are of type {@link Type#INTEGER}.
   *   <li>If type checks pass, the resulting type is {@link Type#STRING}.
   * </ul>
   *
   * @param ctx the context of the 'substring' operation node in the AST
   * @return {@link Type#STRING} if the receiver and indices are valid; otherwise {@link Type#ERROR}
   */
  Type substring(MultiModelOCLParser.SubstringOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    if (!isString(receiverType)) {
      context.error(ctx, "'substring' requires String");
      return Type.ERROR;
    }

    Type startType = context.check(ctx.start);
    Type endType = context.check(ctx.end);

    if (!isInteger(startType)) {
      context.error(ctx, "Start index must be Integer");
    }

    if (!isInteger(endType)) {
      context.error(ctx, "End index must be Integer");
    }

    return recordResult(ctx, Type.STRING, receiverType, startType, endType);
  }

  /**
   * Visits a 'toUpper' operation node in the AST.
   *
   * <p>Delegates to {@link #stringNoArg} for type checking and ensures the receiver is a String.
   * The result type is {@link Type#STRING}.
   *
   * @param ctx the context of the 'toUpper' operation node in the AST
   * @return {@link Type#STRING} if the receiver is a String; otherwise {@link Type#ERROR}
   */
  Type toUpper(MultiModelOCLParser.ToUpperOpContext ctx) {
    return stringNoArg(ctx, "toUpper");
  }

  /**
   * Visits a 'toLower' operation node in the AST.
   *
   * <p>Delegates to {@link #stringNoArg} for type checking and ensures the receiver is a String.
   * The result type is {@link Type#STRING}.
   *
   * @param ctx the context of the 'toLower' operation node in the AST
   * @return {@link Type#STRING} if the receiver is a String; otherwise {@link Type#ERROR}
   */
  Type toLower(MultiModelOCLParser.ToLowerOpContext ctx) {
    return stringNoArg(ctx, "toLower");
  }

  /**
   * Visits an 'indexOf' operation node in the AST.
   *
   * <p>This operation returns the position of a substring within a String receiver.
   *
   * <ul>
   *   <li>Check that the receiver is {@link Type#STRING}.
   *   <li>Check that the argument is {@link Type#STRING}.
   *   <li>If valid, the resulting type is {@link Type#INTEGER}.
   * </ul>
   *
   * @param ctx the context of the 'indexOf' operation node in the AST
   * @return {@link Type#INTEGER} if the receiver and argument are valid; otherwise {@link
   *     Type#ERROR}
   */
  Type indexOf(MultiModelOCLParser.IndexOfOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    if (!isString(receiverType)) {
      context.error(ctx, "'indexOf' requires String");
      return Type.ERROR;
    }

    Type argType = context.check(ctx.arg);
    if (!isString(argType)) {
      context.error(ctx, "Argument must be String");
    }

    return recordResult(ctx, Type.INTEGER, receiverType, argType);
  }

  /**
   * Visits an 'equalsIgnoreCase' operation node in the AST.
   *
   * <p>This operation compares the receiver String with another String argument, ignoring case.
   *
   * <ul>
   *   <li>Check that the receiver is {@link Type#STRING}.
   *   <li>Check that the argument is {@link Type#STRING}.
   *   <li>If valid, the resulting type is {@link Type#BOOLEAN}.
   * </ul>
   *
   * @param ctx the context of the 'equalsIgnoreCase' operation node in the AST
   * @return {@link Type#BOOLEAN} if the receiver and argument are valid; otherwise {@link
   *     Type#ERROR}
   */
  Type equalsIgnoreCase(MultiModelOCLParser.EqualsIgnoreCaseOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    if (!isString(receiverType)) {
      context.error(ctx, "'equalsIgnoreCase' requires String");
      return Type.ERROR;
    }

    Type argType = context.check(ctx.arg);
    if (!isString(argType)) {
      context.error(ctx, "Argument must be String");
    }

    return recordResult(ctx, Type.BOOLEAN, receiverType, argType);
  }

  /**
   * Type checks the {@code toInteger()} operation.
   *
   * @param ctx The toInteger operation node
   * @return Type.INTEGER
   */
  Type toInteger(MultiModelOCLParser.ToIntegerOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!isString(receiverType)) {
      context.error(ctx, "'toInteger' requires String receiver");
      return Type.ERROR;
    }
    return recordResult(ctx, Type.INTEGER, receiverType);
  }

  /**
   * Type checks the {@code toReal()} operation.
   *
   * @param ctx The toReal operation node
   * @return Type.DOUBLE
   */
  Type toReal(MultiModelOCLParser.ToRealOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!isString(receiverType)) {
      context.error(ctx, "'toReal' requires String receiver");
      return Type.ERROR;
    }
    return recordResult(ctx, Type.DOUBLE, receiverType);
  }

  /**
   * Type checks the {@code characters()} operation.
   *
   * <p>Splits a String into a Sequence of single-character Strings.
   *
   * @param ctx The characters operation node
   * @return Sequence(String)
   */
  Type characters(MultiModelOCLParser.CharactersOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!isString(receiverType)) {
      context.error(ctx, "'characters' requires String receiver");
      return Type.ERROR;
    }
    Type resultType = Type.sequence(Type.STRING);
    context.recordType(ctx, resultType);
    return resultType;
  }

  /**
   * Type checks the {@code matches()} operation.
   *
   * <p>Tests whether the receiver matches a regex pattern.
   *
   * @param ctx The matches operation node
   * @return Type.BOOLEAN
   */
  Type matches(MultiModelOCLParser.MatchesOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!isString(receiverType)) {
      context.error(ctx, "'matches' requires String receiver");
      return Type.ERROR;
    }
    Type argType = context.check(ctx.arg);
    if (!isString(argType)) {
      context.error(ctx, "matches() pattern argument must be String, got " + argType);
    }
    return recordResult(ctx, Type.BOOLEAN, receiverType, argType);
  }

  /**
   * Type checks the {@code substituteAll()} operation.
   *
   * @param ctx The substituteAll operation node
   * @return Type.STRING
   */
  Type substituteAll(MultiModelOCLParser.SubstituteAllOpContext ctx) {
    return substitute(ctx, ctx.pattern, ctx.replacement, "substituteAll");
  }

  /**
   * Type checks the {@code substituteFirst()} operation.
   *
   * @param ctx The substituteFirst operation node
   * @return Type.STRING
   */
  Type substituteFirst(MultiModelOCLParser.SubstituteFirstOpContext ctx) {
    return substitute(ctx, ctx.pattern, ctx.replacement, "substituteFirst");
  }

  /**
   * Type checks the {@code tokenize()} operation.
   *
   * <p>Splits the receiver String by a delimiter, returning a Sequence of Strings.
   *
   * @param ctx The tokenize operation node
   * @return Sequence(String)
   */
  Type tokenize(MultiModelOCLParser.TokenizeOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!isString(receiverType)) {
      context.error(ctx, "'tokenize' requires String receiver");
      return Type.ERROR;
    }
    Type argType = context.check(ctx.arg);
    if (!isString(argType)) {
      context.error(ctx, "tokenize() delimiter must be String, got " + argType);
    }
    Type resultType = Type.sequence(Type.STRING);
    context.recordType(ctx, resultType);
    return resultType;
  }

  /** Helper for string operations with no arguments. */
  private Type stringNoArg(ParserRuleContext ctx, String opName) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    if (!isString(receiverType)) {
      context.error(ctx, "'" + opName + "' requires String");
      return Type.ERROR;
    }

    return recordResult(ctx, Type.STRING, receiverType);
  }

  /** Helper for substituteAll / substituteFirst — identical type rules. */
  private Type substitute(
      ParserRuleContext ctx,
      MultiModelOCLParser.ExpCSContext patternCtx,
      MultiModelOCLParser.ExpCSContext replacementCtx,
      String opName) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!isString(receiverType)) {
      context.error(ctx, "'" + opName + "' requires String receiver");
      return Type.ERROR;
    }
    Type patternType = context.check(patternCtx);
    if (!isString(patternType)) {
      context.error(ctx, opName + "() pattern must be String, got " + patternType);
    }
    Type replacementType = context.check(replacementCtx);
    if (!isString(replacementType)) {
      context.error(ctx, opName + "() replacement must be String, got " + replacementType);
    }
    return recordResult(ctx, Type.STRING, receiverType, patternType, replacementType);
  }

  /** Whether {@code type} is a single String: bare, {@code ¡String!} or {@code ¿String?}. */
  private static boolean isString(Type type) {
    return !type.isCollection() && TypeResolver.unwrapToScalar(type).isConformantTo(Type.STRING);
  }

  /** Whether {@code type} is a single Integer: bare, {@code ¡Integer!} or {@code ¿Integer?}. */
  private static boolean isInteger(Type type) {
    return !type.isCollection() && TypeResolver.unwrapToScalar(type).isConformantTo(Type.INTEGER);
  }

  /**
   * Records and returns the result type {@code result}, optional if one of the operands is.
   *
   * @param ctx the operation node
   * @param result the result type for single (non-optional) operands
   * @param operands the types of the receiver and the arguments
   * @return {@code result}, or {@code ¿result?} if an operand is optional
   */
  private Type recordResult(ParserRuleContext ctx, Type result, Type... operands) {
    Type type = result;
    for (Type operand : operands) {
      if (operand.isOptional()) {
        type = Type.optional(result);
        break;
      }
    }
    context.recordType(ctx, type);
    return type;
  }
}
