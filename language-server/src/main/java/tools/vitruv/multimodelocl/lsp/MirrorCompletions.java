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

import java.util.ArrayList;
import java.util.List;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.InsertTextFormat;
import tools.vitruv.multimodelocl.introspection.MirrorOperation;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Completion items for linguistic navigation (#31): {@code introspect()} on model elements, the
 * meta-level operations on mirrors, and — for {@code eGet(f)} results of unknown type — the cast
 * first, followed only by the operations allowed without cast.
 *
 * <p>Generated from {@link MirrorOperations}, so a new whitelist entry is offered automatically.
 */
final class MirrorCompletions {

  private static final String OCL_AS_TYPE = "oclAsType";

  private MirrorCompletions() {}

  /**
   * Whether values of {@code type} are mirrors: {@code Mirror(T)} or a singleton, optional or
   * collection of mirrors.
   */
  static boolean isMirrorValued(Type type) {
    return type.isMirrorType() || type.getElementType().isMirrorType();
  }

  /** The {@code introspect()} item, offered on model elements and collections of them. */
  static CompletionItem introspectItem() {
    return method(
        MirrorOperations.INTROSPECT,
        "introspect()",
        "introspect()",
        "Mirror(T) — read-only view on the Ecore meta-level");
  }

  /** The meta-level operations of a mirror, including {@code element()}. */
  static List<CompletionItem> mirrorOperationItems() {
    List<CompletionItem> items = new ArrayList<>();
    for (MirrorOperation op : MirrorOperations.all()) {
      StringBuilder snippet = new StringBuilder(op.name()).append('(');
      for (int i = 0; i < op.parameters().size(); i++) {
        if (i > 0) {
          snippet.append(", ");
        }
        snippet
            .append("${")
            .append(i + 1)
            .append(':')
            .append(op.parameters().get(i).name())
            .append('}');
      }
      snippet.append(')');
      items.add(
          method(
              op.name(),
              op.signature(),
              snippet.toString(),
              op.resultType().getTypeName() + " — " + op.description()));
    }
    items.add(
        method(
            MirrorOperations.ELEMENT,
            "element()",
            "element()",
            "T — leaves the meta-level, back to the model element"));
    return items;
  }

  /**
   * Items for values of statically unknown type ({@code eGet(f)} results): {@code oclAsType} sorted
   * first, then only the operations allowed without cast, taken from {@code collectionItems}.
   *
   * @param collectionItems the general collection/iterator/type operation items
   * @return the filtered, sorted items
   */
  static List<CompletionItem> unknownValueItems(List<CompletionItem> collectionItems) {
    List<String> allowed = MirrorOperations.typeIndependentOperations();
    List<CompletionItem> items = new ArrayList<>();
    for (CompletionItem item : collectionItems) {
      String name = item.getFilterText();
      if (allowed.contains(name)) {
        item.setSortText((OCL_AS_TYPE.equals(name) ? "0_" : "1_") + name);
        if (OCL_AS_TYPE.equals(name)) {
          item.setDetail("required first: the type of eGet() results is only known at runtime");
        }
        items.add(item);
      }
    }
    return items;
  }

  private static CompletionItem method(String name, String label, String snippet, String detail) {
    CompletionItem item = new CompletionItem(label);
    item.setFilterText(name);
    item.setKind(CompletionItemKind.Method);
    item.setDetail(detail);
    item.setInsertText(snippet);
    item.setInsertTextFormat(InsertTextFormat.Snippet);
    return item;
  }
}
