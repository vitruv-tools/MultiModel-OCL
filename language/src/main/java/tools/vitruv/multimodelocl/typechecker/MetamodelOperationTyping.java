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
import org.eclipse.emf.ecore.EcorePackage;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.types.Type;
import tools.vitruv.multimodelocl.types.UnionClasses;

/**
 * Type rules of the operations on metaclasses and runtime types: {@code allInstances()}, {@code
 * oclIsKindOf}, {@code oclIsTypeOf} and {@code oclAsType}. Extracted from {@link TypeCheckVisitor},
 * which delegates the corresponding {@code visit*Op} methods here.
 */
final class MetamodelOperationTyping {

  private final OperationTypingContext context;

  MetamodelOperationTyping(OperationTypingContext context) {
    this.context = context;
  }

  /**
   * Type checks {@code allInstances()}: requires a metaclass receiver, e.g. {@code
   * Person.allInstances()} is {@code OrderedSet(Person)}.
   *
   * @param ctx The allInstances operation node
   * @return OrderedSet(MetaclassType), or Type.ERROR
   */
  Type allInstances(MultiModelOCLParser.AllInstancesOpContext ctx) {
    return allInstances(ctx, "allInstances");
  }

  /**
   * Type checks a classifier operation {@code allInstances()}, {@code allDirectInstances()} (#34:
   * instances whose class is exactly the receiver) or {@code allIndirectInstances()} (instances of
   * proper subclasses): {@code OrderedSet(T)} for a metaclass receiver {@code T}.
   *
   * @param ctx the operation node
   * @param name the operation name, for the error message
   * @return OrderedSet(MetaclassType), or Type.ERROR
   */
  Type allInstances(ParserRuleContext ctx, String name) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    if (!receiverType.isMetaclassType()) {
      context.error(ctx, name + "() requires metaclass receiver");
      return Type.ERROR;
    }
    if (receiverType.getEClass() == EcorePackage.Literals.ECLASS && !followsTypeName(ctx)) {
      // a computed class (#34): its instances are c.oclInstances(); c.allInstances() would mean
      // "all classes of all registered metamodels"
      context.error(
          ctx,
          name
              + "() needs a type name as receiver, e.g. 'pkg::C."
              + name
              + "()'; for a class computed as a value use 'c.oclInstances()'");
      return Type.ERROR;
    }
    if (UnionClasses.isUnion(receiverType.getEClass())) {
      context.error(
          ctx, name + "() is not defined on a context list " + receiverType + " — name one class");
      return Type.ERROR;
    }

    Type resultType = Type.orderedSet(receiverType);
    context.recordType(ctx, resultType);
    return resultType;
  }

  /**
   * Whether the classifier operation {@code ctx} is the first step after a type name, as in {@code
   * pkg::C.allInstances()} (also for {@code ecore::EClass.allInstances()}).
   */
  private static boolean followsTypeName(ParserRuleContext ctx) {
    ParserRuleContext current = ctx;
    while (current != null && !(current instanceof MultiModelOCLParser.NavigationChainCSContext)) {
      current = current.getParent();
    }
    return current != null
        && current.getParent() instanceof MultiModelOCLParser.PrefixedQualifiedContext qualified
        && !qualified.navigationChainCS().isEmpty()
        && qualified.navigationChainCS().get(0) == current;
  }

  /**
   * Type checks {@code oclIsKindOf(T)}, see {@link #typeTest}.
   *
   * @param ctx The oclIsKindOf operation node
   * @return {@code !Boolean!} or a Boolean collection, see {@link #typeTest}
   */
  Type isKindOf(MultiModelOCLParser.OclIsKindOfOpContext ctx) {
    return typeTest(ctx, ctx.type);
  }

  /**
   * Type checks {@code oclIsTypeOf(T)}, see {@link #typeTest}.
   *
   * @param ctx The oclIsTypeOf operation node
   * @return {@code !Boolean!} or a Boolean collection, see {@link #typeTest}
   */
  Type isTypeOf(MultiModelOCLParser.OclIsTypeOfOpContext ctx) {
    return typeTest(ctx, ctx.type);
  }

  /**
   * Type checks {@code oclIsIndirectKindOf(T)} like the other type tests. It holds for an instance
   * of a proper subtype of T (#34).
   *
   * @param ctx The oclIsIndirectKindOf operation node
   * @return {@code !Boolean!} or a Boolean collection, see {@link #typeTest}
   */
  Type isIndirectKindOf(MultiModelOCLParser.OclIsIndirectKindOfOpContext ctx) {
    return typeTest(ctx, ctx.type);
  }

  /**
   * The type {@code member} with the multiplicity of {@code receiver}: the same collection kind, an
   * optional, or a singleton (also for a bare type, which is implicitly {@code ¡T!}).
   */
  private static Type keepMultiplicity(Type receiver, Type member) {
    if (receiver.isCollection() && !receiver.isSingleton()) {
      return Type.preserveCollectionKind(receiver, member);
    }
    return receiver.isOptional() ? Type.optional(member) : Type.singleton(member);
  }

  /**
   * Type checks {@code oclAsType(T)}. It casts the receiver to the target type while preserving its
   * multiplicity, only the member type τ is replaced:
   *
   * <ul>
   *   <li>{@code ¡Shape! .oclAsType(Box)} → {@code ¡Box!}
   *   <li>{@code ¿Shape? .oclAsType(Box)} → {@code ¿Box?}
   *   <li>{@code ¡Shape! .oclAsType(Box)} → {@code ¿Box?} for a downcast: a {@code Circle} is
   *       dropped
   *   <li>{@code {Shape} .oclAsType(Box)} → {@code {Box}}
   *   <li>{@code [Real] .oclAsType(Set(Integer))} → {@code [Integer]} (a collection target only
   *       contributes its member type, as at runtime)
   * </ul>
   *
   * <p>A cast involving a primitive type whose member types are unrelated (neither conforms to the
   * other) is an error, and so is a cast between two classes no class conforms to (EMF has multiple
   * inheritance, so unrelated classes may have a common subclass).
   *
   * @param ctx the oclAsType operation node
   * @return the cast type with preserved multiplicity, or {@link Type#ERROR}
   */
  Type asType(MultiModelOCLParser.OclAsTypeOpContext ctx) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    Type targetType = context.check(ctx.type);

    if (!isPossibleCast(receiverType, targetType)) {
      context.error(ctx, "Cannot cast " + receiverType + " to unrelated type " + targetType);
      context.recordType(ctx, Type.ERROR);
      return Type.ERROR;
    }
    if (targetType.isCollection() && !targetType.isSingleton()) {
      // the evaluator casts the members and keeps the receiver's kind: only the member counts
      targetType = memberType(targetType);
    }

    MetaclassCasts.Kind kind = metaclassCast(receiverType, targetType);
    if (kind == MetaclassCasts.Kind.IMPOSSIBLE) {
      context.error(
          ctx,
          "Cannot cast "
              + receiverType
              + " to unrelated type "
              + targetType
              + " (no class is a kind of both, so the result would always be empty)");
      context.recordType(ctx, Type.ERROR);
      return Type.ERROR;
    }
    Type resultType = keepMultiplicity(receiverType, targetType);
    if (kind == MetaclassCasts.Kind.MAY_FAIL && !receiverType.isCollection()) {
      resultType = Type.optional(memberType(targetType)); // a downcast may drop the element
    }

    context.recordType(ctx, resultType);
    context.recordType(ctx.type, targetType);
    return resultType;
  }

  /**
   * Type checks a type test ({@code oclIsKindOf}/{@code oclIsTypeOf}): a single {@code !Boolean!}
   * for a singleton {@code !T!} or bare metaclass receiver, {@code ?Boolean?} for an optional
   * receiver (empty if it is), one Boolean per element (same collection kind) for a multi-valued
   * receiver. A singleton must not be wrapped in a set first, or the result would be {@code
   * {Boolean}} instead of {@code !Boolean!}.
   */
  private Type typeTest(ParserRuleContext ctx, MultiModelOCLParser.TypeExpCSContext type) {
    Type receiverType = context.receiver();
    if (receiverType == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }

    Type targetType = context.check(type);

    Type resultType = keepMultiplicity(receiverType, Type.BOOLEAN);

    context.recordType(ctx, resultType);
    context.recordType(type, targetType);
    return resultType;
  }

  /**
   * How a cast between two classes behaves, see {@link MetaclassCasts}; {@code ALWAYS} if one of
   * the member types is no class.
   */
  private MetaclassCasts.Kind metaclassCast(Type source, Type target) {
    Type from = memberType(source);
    Type to = memberType(target);
    if (!from.isMetaclassType() || !to.isMetaclassType()) {
      return MetaclassCasts.Kind.ALWAYS;
    }
    return MetaclassCasts.classify(from.getEClass(), to.getEClass(), context.metamodels());
  }

  /**
   * Whether a value of {@code source} can be an instance of {@code target}. Casts between two
   * metaclasses pass here and are classified by {@link #metaclassCast}; casts involving a primitive
   * type must be related by conformance in either direction, or one of them is untyped.
   */
  private static boolean isPossibleCast(Type source, Type target) {
    Type from = memberType(source);
    Type to = memberType(target);
    if (from == Type.ERROR || to == Type.ERROR || from == Type.ANY || to == Type.ANY) {
      return true;
    }
    if (from == Type.UNKNOWN) {
      // the result of eGet(f) (#31): its type is only known at runtime, so any cast may succeed
      return true;
    }
    if (from.isMetaclassType() && to.isMetaclassType()) {
      return true;
    }
    return from.isConformantTo(to) || to.isConformantTo(from);
  }

  /** The member type of {@code type}: unwraps singleton, optional and collection types. */
  private static Type memberType(Type type) {
    Type member = type;
    while (member.isSingleton() || member.isOptional() || member.isCollection()) {
      Type element = member.getElementType();
      if (element == member) {
        break;
      }
      member = element;
    }
    return member;
  }
}
