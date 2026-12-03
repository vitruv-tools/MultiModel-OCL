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
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EPackage;
import tools.vitruv.multimodelocl.model.EcoreLookup;
import tools.vitruv.multimodelocl.model.ModelAccess;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Default implementation of the {@link SymbolTable} interface.
 *
 * <p>This implementation maintains a hierarchy of {@link Scope}s and starts with a {@link
 * GlobalScope} as the initial and current scope.
 *
 * <p>Variables are defined in the currently active scope, whereas types are always defined in the
 * global scope.
 *
 * <p>The symbol table also provides a unified lookup mechanism for semantic {@link Type}s,
 * including primitive OCL types and metamodel-based types.
 *
 * @see SymbolTable
 * @see Scope
 * @see GlobalScope
 */
public class SymbolTableImpl implements SymbolTable {

  /** The global (outermost) scope of the symbol table. */
  private final GlobalScope globalScope;

  /**
   * Wrapper providing access to the underlying EMF metamodels.
   *
   * <p>Used to resolve qualified metamodel types (e.g., {@code Metamodel::Class}).
   */
  private final ModelAccess wrapper;

  /** The currently active scope. */
  private Scope currentScope;

  /**
   * Creates a new symbol table instance.
   *
   * <p>The symbol table is initialized with a {@link GlobalScope} as the current scope.
   *
   * @param wrapper the metamodel wrapper used to resolve metamodel types
   */
  public SymbolTableImpl(ModelAccess wrapper) {
    this.globalScope = new GlobalScope();
    this.currentScope = globalScope;
    this.wrapper = wrapper;
  }

  @Override
  public void enterScope(Scope newScope) {
    currentScope = newScope;
  }

  @Override
  public void exitScope() {
    if (currentScope.getEnclosingScope() != null) {
      currentScope = currentScope.getEnclosingScope();
    }
  }

  @Override
  public void defineVariable(VariableSymbol symbol) {
    currentScope.defineVariable(symbol);
  }

  @Override
  public void defineType(TypeSymbol symbol) {
    // Types are only defined in the global scope
    globalScope.defineType(symbol);
  }

  @Override
  public VariableSymbol resolveVariable(String name) {
    return currentScope.resolveVariable(name);
  }

  @Override
  public TypeSymbol resolveType(String name) {
    return currentScope.resolveType(name);
  }

  @Override
  public Scope getCurrentScope() {
    return currentScope;
  }

  @Override
  public Scope getGlobalScope() {
    return globalScope;
  }

  /**
   * Looks up a semantic {@link Type} by name.
   *
   * <p>The lookup proceeds in the following order:
   *
   * <ol>
   *   <li>Primitive OCL types ({@code Integer}, {@code Double}, {@code Float}, {@code String},
   *       {@code Boolean})
   *   <li>Qualified metamodel types of the form {@code Metamodel::Class}
   *   <li>Unqualified metamodel types registered in the global scope
   *   <li>Short-name fallback: search all loaded metamodels for a class whose simple name matches
   *       (handles unqualified type annotations like {@code Coordinate} in let-expressions)
   * </ol>
   *
   * @param typeName the name of the type (qualified or unqualified)
   * @return the resolved {@link Type}, or {@code null} if not found
   */
  @Override
  public Type lookupType(String typeName) {
    // 1. Primitive types
    Type primitiveType = Type.fromPrimitiveTypeName(typeName);
    if (primitiveType != null) {
      return primitiveType;
    }

    // 2. Qualified metamodel type (Metamodel::Class)
    Type qualifiedType = lookupQualifiedType(typeName);
    if (qualifiedType != null) {
      return qualifiedType;
    }

    // An ambiguous short name (enumeration vs. class, or two enumerations) resolves to nothing:
    // binding it to the first candidate would silently change the meaning of the constraint
    if (ambiguityOf(typeName) != null) {
      return null;
    }

    // 3. Unqualified type registered in the global scope (e.g., via SymbolTableBuilder)
    TypeSymbol symbol = globalScope.resolveType(typeName);
    if (symbol != null && symbol.getType() != null) {
      return symbol.getType();
    }

    // 4. Short-name fallback: search all loaded metamodels
    //    Handles unqualified annotations like "Coordinate" in let-declarations
    EClass eClass = wrapper.resolveEClassByShortName(typeName);
    if (eClass != null) {
      return Type.metaclassType(eClass);
    }

    // 5. Unqualified enumeration, named like in its literals (Enum::LITERAL), e.g. oclAsType(Color)
    if (!typeName.contains("::")) {
      EEnum eEnum = wrapper.resolveEEnum(typeName);
      if (eEnum != null) {
        return Type.enumType(eEnum);
      }
    }

    return null;
  }

  /**
   * Resolves a qualified metamodel type ({@code Metamodel::Class} or {@code Metamodel::Enum}).
   *
   * @return the type, or {@code null} if {@code typeName} is not a resolvable qualified name
   */
  private Type lookupQualifiedType(String typeName) {
    String[] parts = typeName.split("::");
    if (parts.length != 2) {
      return null;
    }
    EClass eClass = wrapper.resolveEClass(parts[0], parts[1]);
    if (eClass != null) {
      return Type.metaclassType(eClass);
    }
    // Qualified enumeration (Metamodel::Enum), e.g. oclAsType(pal::Color)
    EEnum eEnum = wrapper.resolveEEnum(parts[0], parts[1]);
    return eEnum != null ? Type.enumType(eEnum) : null;
  }

  @Override
  public String ambiguityOf(String typeName) {
    if (typeName.contains("::")
        || Type.fromPrimitiveTypeName(typeName) != null
        || globalScope.resolveType(typeName) != null) {
      return null; // qualified, primitive or explicitly registered: never ambiguous
    }
    List<EClassifier> candidates = shortNameCandidates(typeName);
    boolean namesAnEnumeration = candidates.stream().anyMatch(EEnum.class::isInstance);
    if (candidates.size() < 2 || !namesAnEnumeration) {
      return null; // equally named classes keep resolving to the first one, as before
    }
    // registry order is arbitrary: sort for a stable message and suggestion
    candidates.sort(Comparator.comparing(SymbolTableImpl::qualifiedName));
    List<String> described = new ArrayList<>();
    for (EClassifier candidate : candidates) {
      described.add(
          (candidate instanceof EEnum ? "enumeration " : "class ") + qualifiedName(candidate));
    }
    return "Ambiguous type name '"
        + typeName
        + "': it names "
        + String.join(" and ", described)
        + " — qualify it, e.g. '"
        + qualifiedName(candidates.get(0))
        + "'";
  }

  /** Every class and enumeration named {@code shortName} in the loaded metamodels, once each. */
  private List<EClassifier> shortNameCandidates(String shortName) {
    Set<EPackage> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    List<EClassifier> candidates = new ArrayList<>();
    for (EPackage ePackage : wrapper.metamodelPackages()) {
      collectCandidates(ePackage, shortName, visited, candidates);
    }
    return candidates;
  }

  private static void collectCandidates(
      EPackage ePackage, String shortName, Set<EPackage> visited, List<EClassifier> candidates) {
    if (!visited.add(ePackage)) {
      return;
    }
    EClassifier classifier = ePackage.getEClassifier(shortName);
    if ((classifier instanceof EClass || classifier instanceof EEnum)
        && candidates.stream().noneMatch(c -> c == classifier)) {
      candidates.add(classifier);
    }
    for (EPackage subPackage : ePackage.getESubpackages()) {
      collectCandidates(subPackage, shortName, visited, candidates);
    }
  }

  private static String qualifiedName(EClassifier classifier) {
    return EcoreLookup.rootPackage(classifier).getName() + "::" + classifier.getName();
  }
}
