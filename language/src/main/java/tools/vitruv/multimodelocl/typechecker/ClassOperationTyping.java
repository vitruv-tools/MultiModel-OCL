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
import java.util.Optional;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcorePackage;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.introspection.ClassOperations;
import tools.vitruv.multimodelocl.types.Type;
import tools.vitruv.multimodelocl.types.UnionClasses;

/**
 * Type rules of the class-level operations of #34 that are no grammar keywords ({@code
 * c.oclInstances()}, {@code c.oclSubtypes()}, {@code c.oclAllSubtypes()}, see {@link
 * ClassOperations}) and of property access on {@code self} of a context {@code {A, B}}.
 */
public final class ClassOperationTyping {

  private static final Type ECLASS = Type.metaclassType(EcorePackage.Literals.ECLASS);
  private static final Type EOBJECT = Type.metaclassType(EcorePackage.Literals.EOBJECT);
  private static final Type EENUM = Type.metaclassType(EcorePackage.Literals.EENUM);
  private static final Type EDATATYPE = Type.metaclassType(EcorePackage.Literals.EDATA_TYPE);
  private static final Type ECLASSIFIER = Type.metaclassType(EcorePackage.Literals.ECLASSIFIER);

  private final OperationTypingContext context;

  ClassOperationTyping(OperationTypingContext context) {
    this.context = context;
  }

  /**
   * Type checks the call if it is a class operation.
   *
   * @param ctx the operation call, parsed as unknown operation
   * @return the result type, or empty if the call is no class operation
   */
  Optional<Type> check(MultiModelOCLParser.UnknownOpCSContext ctx) {
    String name = ctx.opName.getText();
    if (ClassOperations.TYPE.equals(name)) {
      for (MultiModelOCLParser.ExpCSContext argument : ctx.args) {
        context.check(argument);
      }
      Type result = oclType(ctx, context.receiver());
      context.recordType(ctx, result);
      return Optional.of(result);
    }
    if (ClassOperations.lookup(name).isEmpty()) {
      return Optional.empty();
    }
    for (MultiModelOCLParser.ExpCSContext argument : ctx.args) {
      context.check(argument);
    }
    Type result = type(ctx, name, context.receiver());
    context.recordType(ctx, result);
    return Optional.of(result);
  }

  private Type type(MultiModelOCLParser.UnknownOpCSContext ctx, String name, Type receiver) {
    if (receiver == null || receiver == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!ctx.args.isEmpty()) {
      context.error(ctx.opName, name + "() expects 0 arguments, got " + ctx.args.size());
      return Type.ERROR;
    }
    Type member = receiver.isCollection() ? receiver.getElementType() : receiver;
    while (member.isExplicitCollectionType() && member.getElementType() != member) {
      member = member.getElementType();
    }
    if (!member.isConformantTo(ECLASS)) {
      context.error(
          ctx.opName,
          name
              + "() requires an ecore::EClass receiver, got "
              + receiver
              + " — a type name is one, e.g. 'pkg::Class."
              + name
              + "()', or 'x.introspect().eClass()."
              + name
              + "()'");
      return Type.ERROR;
    }
    return Type.set(ClassOperations.INSTANCES.equals(name) ? EOBJECT : ECLASS);
  }

  /**
   * Types {@code x.oclType()} as in plain OCL: the type of the value {@code x} — the (runtime)
   * class of an object ({@code ecore::EClass}), the {@code ecore::EEnum} of an enum value, the
   * Ecore data type of a data value ({@code ecore::EDataType}: EString, EInt, EDouble, EFloat,
   * EBoolean), lifted like a property (each distinct type once for collections). Not defined on
   * mirrors: there {@code m.eClass()} gives the class of the mirrored element.
   */
  private Type oclType(MultiModelOCLParser.UnknownOpCSContext ctx, Type receiver) {
    if (receiver == null || receiver == Type.ERROR) {
      return Type.ERROR; // already reported upstream
    }
    if (!ctx.args.isEmpty()) {
      context.error(ctx.opName, "oclType() expects 0 arguments, got " + ctx.args.size());
      return Type.ERROR;
    }
    Type member = memberType(receiver);
    if (member.isMirrorType()) {
      context.error(
          ctx.opName,
          "oclType() is not defined on a mirror "
              + receiver
              + " — use 'm.eClass()' on the"
              + " meta-level, or 'x.oclType()' on the model element");
      return Type.ERROR;
    }
    Type element;
    if (member.isMetaclassType()) {
      element = ECLASS;
    } else if (member.isEnumType()) {
      element = EENUM;
    } else if (member == Type.ANY || member == Type.UNKNOWN) {
      element = ECLASSIFIER;
    } else {
      element = EDATATYPE;
    }
    if (receiver.isCollection()) {
      return Type.set(element);
    }
    return receiver.isOptional() ? Type.optional(element) : element;
  }

  private static Type memberType(Type type) {
    Type member = type.isCollection() ? type.getElementType() : type;
    while (member.isExplicitCollectionType() && member.getElementType() != member) {
      member = member.getElementType();
    }
    return member;
  }

  /**
   * Checks an access to the feature {@code name} on {@code self} of a context {@code {A, B}}: every
   * member class must have it, with the same OCL type.
   *
   * @param receiverType the (member) type of the receiver, a union type
   * @param name the feature name
   * @return an error message, or {@code null} if the access is type safe
   */
  public static String unionFeatureError(Type receiverType, String name) {
    if (!receiverType.isMetaclassType() || !UnionClasses.isUnion(receiverType.getEClass())) {
      return null;
    }
    List<EStructuralFeature> features = UnionClasses.memberFeatures(receiverType.getEClass(), name);
    List<org.eclipse.emf.ecore.EClass> members = UnionClasses.members(receiverType.getEClass());
    StringBuilder missing = new StringBuilder();
    for (int i = 0; i < features.size(); i++) {
      if (features.get(i) == null) {
        missing.append(missing.isEmpty() ? "" : ", ").append(qualified(members.get(i)));
      }
    }
    if (features.stream().allMatch(f -> f == null)) {
      return null; // an ordinary unknown property, reported as such
    }
    if (!missing.isEmpty()) {
      return "'"
          + name
          + "' is not a feature of every class of "
          + receiverType
          + ": missing in "
          + missing;
    }
    Type first = FeatureTypeMapper.featureType(features.get(0));
    StringBuilder types = new StringBuilder();
    boolean differ = false;
    for (int i = 0; i < features.size(); i++) {
      Type type = FeatureTypeMapper.featureType(features.get(i));
      differ |= !type.equals(first);
      types.append(i == 0 ? "" : ", ").append(qualified(members.get(i))).append(" : ").append(type);
    }
    return differ
        ? "'"
            + name
            + "' has different types in the classes of "
            + receiverType
            + " ("
            + types
            + ") — a context {A, B} only offers features of the same type in every class"
        : null;
  }

  private static String qualified(org.eclipse.emf.ecore.EClass eClass) {
    return eClass.getEPackage().getName() + "::" + eClass.getName();
  }
}
