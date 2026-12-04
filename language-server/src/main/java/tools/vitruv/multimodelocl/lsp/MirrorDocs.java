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

package tools.vitruv.multimodelocl.lsp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.vitruv.multimodelocl.introspection.ClassOperations;
import tools.vitruv.multimodelocl.introspection.MirrorOperation;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.lsp.OclOperationDocs.OperationDoc;
import tools.vitruv.multimodelocl.lsp.OclOperationDocs.ParamDoc;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Editor documentation for linguistic navigation (#31): operation hovers for {@code introspect()},
 * {@code element()} and the mirror whitelist, and explanatory type cards for {@code Mirror(T)} and
 * the statically unknown result type of {@code eGet(f)}.
 *
 * <p>Generated from {@link MirrorOperations}, so a new whitelist entry is documented automatically.
 */
final class MirrorDocs {

  private static final String MIRROR_INTRO =
      "A mirror is a **read-only** view of a model element on the Ecore meta-level. It offers only"
          + " side-effect-free `EObject` operations; model properties are not accessible on it.";

  private static final String EGET_CAST =
      """
      The type of the result depends on the feature `f` (an `EAttribute` yields data values, an \
      `EReference` model elements) and is therefore only known at runtime. Before any \
      type-dependent use you must state the expected type with `oclAsType(T)`:

      ```ocl
      m.eGet(f).oclAsType(String)
      m.eGet(f).oclAsType(family::Member).firstName
      m.eGet(f).oclAsType(ecore::EObject).introspect()
      m.eGet(f).oclAsType(Color)
      ```

      The cast is checked: values of another type are dropped. An enum value is no \
      `String`; cast the values of an enum attribute to their enumeration, e.g. \
      `oclAsType(Color)` or `oclAsType(pkg::Color)`.\
      """;

  /** The token of the shorthand {@code #…#} (#33); hovering either {@code #} shows its doc. */
  static final String SHORTHAND = "#";

  private MirrorDocs() {}

  /**
   * Hover documentation for the class operations {@code oclInstances()}, {@code oclSubtypes()} and
   * {@code oclAllSubtypes()} (#34), keyed by operation name.
   *
   * @return the documentation entries in declaration order
   */
  static Map<String, OperationDoc> classOperationDocs() {
    Map<String, OperationDoc> docs = new LinkedHashMap<>();
    docs.put(
        ClassOperations.TYPE,
        new OperationDoc(
            "x.oclType() → the type of x",
            """
            As in plain OCL, the type of the value:

            - an object: its (runtime) class, an `ecore::EClass`
            - an enum value: its `ecore::EEnum`
            - a data value: its Ecore data type (`EString`, `EInt`, `EDouble`, `EFloat`, \
            `EBoolean`)
            - a collection: the distinct types of its elements

            The result is an ordinary Ecore object: its properties are available \
            (`self.oclType().ePackage`), the reflective operations only on the meta-level, \
            e.g. `self.#eClass().ePackage#`.\
            """,
            "`ecore::EClass`, `ecore::EEnum` or `ecore::EDataType`; a set for a collection",
            List.of()));
    for (ClassOperations.ClassOperation op : ClassOperations.all()) {
      docs.put(
          op.name(),
          new OperationDoc(
              op.signature(),
              Character.toUpperCase(op.description().charAt(0))
                  + op.description().substring(1)
                  + ". The receiver is a class as a value: a type name (`pkg::C`), the result of"
                  + " `x.introspect().eClass()`, or of `ecore::EClass.allInstances()`.",
              op.name().equals(ClassOperations.INSTANCES)
                  ? "`Set(ecore::EObject)`, the union for a collection of classes"
                  : "`Set(ecore::EClass)`, the union for a collection of classes",
              List.of()));
    }
    return docs;
  }

  /**
   * Hover documentation for {@code introspect()}, {@code element()} and every whitelisted mirror
   * operation, keyed by operation name.
   *
   * @return the documentation entries in declaration order
   */
  static Map<String, OperationDoc> operationDocs() {
    Map<String, OperationDoc> docs = new LinkedHashMap<>();
    docs.put(
        SHORTHAND,
        new OperationDoc(
            "x.#e1. … .en#",
            "Shorthand for linguistic navigation: `x.#e1. … .en#` means"
                + " `x.introspect().e1. … .en`, followed by `element()` if the chain ends on"
                + " mirrors (element-wise for collections). If it ends on an Ecore object or a"
                + " plain value, e.g. `x.#eClass().name#`, the closing `#` adds nothing. The steps"
                + " inside"
                + " are mirror operations ("
                + mirrorOperationList()
                + "); `#…#` cannot be nested.\n\n"
                + "```ocl\n"
                + "self.#eContainer()#            -- self.introspect().eContainer().element()\n"
                + "self.#eClass().name#           -- self.introspect().eClass().name\n"
                + "```",
            "The model elements, Ecore objects or values the chain ends on",
            List.of()));
    docs.put(
        MirrorOperations.INTROSPECT,
        new OperationDoc(
            "T.introspect() → Mirror(T)",
            "Enters the Ecore meta-level: returns a mirror of the model element. "
                + MIRROR_INTRO
                + " Available on a mirror: "
                + mirrorOperationList()
                + ". Return to the model level with `element()`.",
            "`Mirror(T)`, element-wise for collections",
            List.of()));
    docs.put(
        MirrorOperations.ELEMENT,
        new OperationDoc(
            "Mirror(T).element() → T",
            "Leaves the meta-level: returns the mirrored model element, so `element()` brings you"
                + " back to the model level, where its properties can be navigated again."
                + " `x.introspect().element()` has the type of `x`.",
            "the model element of type `T`, element-wise for collections",
            List.of()));
    for (MirrorOperation op : MirrorOperations.all()) {
      docs.put(op.name(), operationDoc(op));
    }
    return docs;
  }

  private static OperationDoc operationDoc(MirrorOperation op) {
    StringBuilder description = new StringBuilder("Meta-level operation on a mirror: ");
    description.append(op.description()).append('.');
    if (op.resultType().isUnknownValued()) {
      description.append("\n\n").append(EGET_CAST);
    }
    for (MirrorOperation.Refinement refinement : op.refinements()) {
      description
          .append("\n\n**More precise without cast:** if `")
          .append(op.parameters().get(refinement.parameterIndex()).name())
          .append("` is statically `")
          .append(refinement.argumentType().getTypeName())
          .append("`, the result is `")
          .append(refinement.resultType().getTypeName())
          .append("` and can be used without cast (e.g. `m.eGet(r).eClass()` for `r` in")
          .append(" `m.eClass().eAllReferences`).");
    }
    List<ParamDoc> params =
        op.parameters().stream()
            .map(p -> new ParamDoc(p.name(), p.type().getTypeName(), "the feature to read"))
            .toList();
    return new OperationDoc(
        "Mirror(T)." + op.signature() + " → " + op.resultType().getTypeName(),
        description.toString(),
        "`" + op.resultType().getTypeName() + "`; mirrors are mapped element-wise",
        params);
  }

  /**
   * Explanatory type card for mirror-valued and unknown-valued types.
   *
   * @param type the type to describe
   * @return the Markdown card body after the type line, or null for other types
   */
  static String typeExplanation(Type type) {
    if (type.isUnknownValued()) {
      return "*The type of these values is only known at runtime (e.g. the result of"
          + " `eGet(f)`).* Cast with `oclAsType(T)` before any type-dependent use, e.g."
          + " `m.eGet(f).oclAsType(String)`; values of another type are dropped, and enum"
          + " values are cast to their enumeration (`oclAsType(Color)`).\n\n"
          + "**Allowed without cast:** "
          + MirrorOperations.typeIndependentOperations().stream()
              .map(name -> "`" + name + "()`")
              .collect(Collectors.joining(", "));
    }
    if (type.getElementType().isMirrorType()) {
      return MIRROR_INTRO
          + "\n\n**Meta-level operations:** "
          + mirrorOperationList()
          + "\n\nUse `element()` to return to the model level.";
    }
    return null;
  }

  private static String mirrorOperationList() {
    String ops =
        MirrorOperations.all().stream()
            .map(op -> "`" + op.signature() + "`")
            .collect(Collectors.joining(", "));
    return ops + ", `" + MirrorOperations.ELEMENT + "()`";
  }
}
