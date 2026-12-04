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

package tools.vitruv.multimodelocl.symboltable;

import java.util.ArrayList;
import java.util.List;
import org.antlr.v4.runtime.Token;
import org.eclipse.emf.ecore.EClass;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.types.Type;
import tools.vitruv.multimodelocl.types.UnionClasses;

/**
 * Resolves the type of a context list {@code context {A, B} inv: …} (#34) to a union type (see
 * {@link UnionClasses}). Shared by the symbol table builder, which reports the problems, and the
 * type checker.
 */
public final class ContextTypes {

  /**
   * A problem of a context list.
   *
   * @param token where to report it
   * @param message the message
   */
  public record Problem(Token token, String message) {}

  /**
   * The resolved type of a context list, or the problems that prevent it.
   *
   * @param type the union type, or {@code null} if there are problems
   * @param problems the problems; empty if {@code type} is set
   */
  public record Resolution(Type type, List<Problem> problems) {}

  private ContextTypes() {}

  /**
   * Resolves a context list. Every listed name must be a class, no class may be listed twice, and a
   * context list cannot declare an operation.
   *
   * @param ctx the context declaration (with a {@code contextTypeListCS})
   * @param symbolTable resolves the listed type names
   * @return the union type or the problems
   */
  public static Resolution resolve(
      MultiModelOCLParser.ClassifierContextCSContext ctx, SymbolTable symbolTable) {
    List<Problem> problems = new ArrayList<>();
    List<EClass> members = new ArrayList<>();
    for (MultiModelOCLParser.ContextTypeCSContext entry : ctx.contextTypeListCS().types) {
      String name =
          entry.metamodel != null
              ? entry.metamodel.getText() + "::" + entry.className.getText()
              : entry.contextName.getText();
      Type type = symbolTable.lookupType(name);
      String problem = entryProblem(name, type, symbolTable, members);
      if (problem != null) {
        problems.add(new Problem(entry.getStart(), problem));
      } else {
        members.add(type.getEClass());
      }
    }
    if (ctx.operationName != null) {
      problems.add(
          new Problem(
              ctx.operationName,
              "A context list {A, B} cannot be an operation context — declare the operation on"
                  + " one class"));
    }
    if (!problems.isEmpty() || members.size() < 2) {
      return new Resolution(null, problems);
    }
    return new Resolution(Type.metaclassType(UnionClasses.of(members)), List.of());
  }

  /**
   * Checks one listed context type.
   *
   * @return the problem message, or {@code null} if {@code type} is a class not listed yet
   */
  private static String entryProblem(
      String name, Type type, SymbolTable symbolTable, List<EClass> members) {
    if (type == null || type == Type.ERROR) {
      String ambiguity = symbolTable.ambiguityOf(name);
      return ambiguity != null ? ambiguity : "Unknown context type '" + name + "'";
    }
    if (!type.isMetaclassType() || type.getEClass() == null) {
      return "'" + name + "' cannot be a context type: a context must be a class";
    }
    if (members.contains(type.getEClass())) {
      return "'" + name + "' is listed twice";
    }
    return null;
  }
}
