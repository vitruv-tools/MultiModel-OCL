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

package tools.vitruv.multimodelocl.analysis;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.ParseTreeProperty;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EStructuralFeature;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.types.NullableAttributes;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Syntactic analysis of whether an expression always yields exactly one value, whatever the model
 * state, i.e. never "no value" ({@code []}).
 *
 * <p>Follows the evaluator's OCL♯ semantics (Steimann et al., Meet OCL♯, SoSyM 2025, Fig. 4): a
 * binary operator yields one value only if both operands do, otherwise {@code []}. Exactly one
 * value is therefore guaranteed for:
 *
 * <ul>
 *   <li>equality and inequality ({@code ==}, {@code !=}), which are total;
 *   <li>the ordering comparisons, {@code and}, {@code or}, {@code xor} and {@code implies}, and
 *       {@code not}, if all their operands are guaranteed single values;
 *   <li>{@code size}, {@code count}, {@code includes/excludes(All)}, {@code isEmpty/notEmpty},
 *       {@code forAll}, {@code exists}, {@code one} and {@code isUnique};
 *   <li>literals, also in parentheses, {@code +}, {@code -}, {@code *} and unary minus over
 *       guaranteed single values;
 *   <li>given the type checker's node types: {@code self}, an iterator variable and a {@code let}
 *       variable whose initializer is a guaranteed single value, each possibly followed by one step
 *       to a single-valued attribute that EMF never returns {@code null} for (a primitive type or
 *       an enum, see {@link NullableAttributes#isNeverNull}); a variable typed {@code OclAny} is
 *       not trusted, since its elements may be of any kind.
 * </ul>
 *
 * <p>Conservative: anything else (other navigation, {@code if}, {@code /}, {@code first()}, casts,
 * {@code @pre}, ...) counts as possibly empty. Used by the evaluator to decide whether skipping a
 * logical operand is unobservable.
 */
public final class SingleValueAnalysis {

  /** The type checker's node types, or {@code null} for the purely syntactic rules. */
  private final ParseTreeProperty<Type> nodeTypes;

  /** Result of {@link #singleInitializer} per {@code let} declaration. */
  private final Map<ParseTree, Boolean> initializers = new IdentityHashMap<>();

  private SingleValueAnalysis(ParseTreeProperty<Type> nodeTypes) {
    this.nodeTypes = nodeTypes;
  }

  /**
   * Whether evaluating {@code node} always yields exactly one value.
   *
   * @param node a parse-tree node of an expression
   * @return {@code true} if {@code node} can never evaluate to {@code []} or to several values
   */
  public static boolean isGuaranteedSingleValue(ParseTree node) {
    return isGuaranteedSingleValue(node, null);
  }

  /**
   * Whether evaluating {@code node} always yields exactly one value, also using the node types of
   * the type checker for variables and attribute access.
   *
   * @param node a parse-tree node of an expression
   * @param nodeTypes the type checker's node types of the tree, or {@code null} for the purely
   *     syntactic rules
   * @return {@code true} if {@code node} can never evaluate to {@code []} or to several values
   */
  public static boolean isGuaranteedSingleValue(ParseTree node, ParseTreeProperty<Type> nodeTypes) {
    return new SingleValueAnalysis(nodeTypes).single(node);
  }

  private boolean single(ParseTree node) {
    if (node instanceof MultiModelOCLParser.ExpCSContext e) {
      return single(e.infixedExpCS());
    }
    if (node instanceof MultiModelOCLParser.PrefixedExprContext e) {
      return single(e.prefixedExpCS());
    }
    if (node instanceof MultiModelOCLParser.EqualityComparisonContext
        || node instanceof MultiModelOCLParser.InequalityComparisonContext) {
      return true;
    }
    if (node instanceof MultiModelOCLParser.LessThanComparisonContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.LessThanOrEqualComparisonContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.GreaterThanComparisonContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.GreaterThanOrEqualComparisonContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.LogicalAndContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.LogicalOrContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.LogicalXorContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.ImplicationContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.AdditiveContext c) {
      return bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.MultiplicativeContext c) {
      // integer division by zero yields no value
      return "*".equals(c.op.getText()) && bothSingle(c.left, c.right);
    }
    if (node instanceof MultiModelOCLParser.UnaryMinusContext minus) {
      return single(minus.operand);
    }
    if (node instanceof MultiModelOCLParser.LogicalNotContext not) {
      return single(not.operand);
    }
    if (node instanceof MultiModelOCLParser.PrimaryWithNavContext nav) {
      return isGuaranteedSingleNavigation(nav);
    }
    if (node instanceof MultiModelOCLParser.PrefixedQualifiedContext q) {
      List<MultiModelOCLParser.NavigationChainCSContext> chain = q.navigationChainCS();
      return !chain.isEmpty() && isGuaranteedSingleStep(chain.get(chain.size() - 1));
    }
    return false;
  }

  private boolean bothSingle(ParseTree left, ParseTree right) {
    return single(left) && single(right);
  }

  private boolean isGuaranteedSingleNavigation(MultiModelOCLParser.PrimaryWithNavContext nav) {
    List<MultiModelOCLParser.NavigationChainCSContext> chain = nav.navigationChainCS();
    if (!chain.isEmpty() && isGuaranteedSingleStep(chain.get(chain.size() - 1))) {
      return true;
    }
    if (chain.size() > 1 || !singleBase(nav.base)) {
      return false;
    }
    return chain.isEmpty() || isNeverNullAttributeStep(nav.base, chain.get(0));
  }

  /** Whether the base expression of a navigation always yields exactly one value. */
  private boolean singleBase(MultiModelOCLParser.PrimaryExpCSContext base) {
    if (base instanceof MultiModelOCLParser.LiteralContext) {
      return true;
    }
    if (base instanceof MultiModelOCLParser.NestedContext nested) {
      List<MultiModelOCLParser.ExpCSContext> exps = nested.nestedExpCS().expCS();
      return exps.size() == 1 && single(exps.get(0));
    }
    if (nodeTypes == null) {
      return false;
    }
    if (base instanceof MultiModelOCLParser.SelfContext) {
      return true;
    }
    if (base instanceof MultiModelOCLParser.LetBindingContext let) {
      List<MultiModelOCLParser.ExpCSContext> bodies = let.letExpCS().expCS();
      return bodies.size() == 1 && single(bodies.get(0));
    }
    if (base instanceof MultiModelOCLParser.VariableContext variable) {
      return hasTrustedType(baseType(base))
          && singleVariable(variable, variable.variableExpCS().varName.getText());
    }
    return false;
  }

  /**
   * Whether a static type describes its values precisely enough to rely on: not {@code OclAny} or
   * unknown (an element may be of any kind, e.g. a string where arithmetic expects a number).
   */
  private static boolean hasTrustedType(Type type) {
    return type != null
        && type != Type.ANY
        && type != Type.UNKNOWN
        && type != Type.ERROR
        && (!type.isSingleton()
            || type.getElementType() == type
            || hasTrustedType(type.getElementType()));
  }

  /**
   * Whether the variable {@code name} referenced at {@code use} is bound to exactly one value: an
   * iterator variable (bound to one element per iteration) or a {@code let} variable whose
   * initializer is a guaranteed single value. The innermost binding of the name decides; an
   * accumulator of {@code iterate} or an unknown binding is not trusted.
   */
  private boolean singleVariable(ParserRuleContext use, String name) {
    ParserRuleContext child = use;
    for (ParserRuleContext scope = use.getParent(); scope != null; scope = scope.getParent()) {
      if (scope instanceof MultiModelOCLParser.LetExpCSContext let) {
        MultiModelOCLParser.VariableDeclarationContext declaration =
            visibleDeclaration(let, child == let.variableDeclarations() ? use : null, name);
        if (declaration != null) {
          return singleInitializer(declaration);
        }
      }
      if (scope instanceof MultiModelOCLParser.IterateOpContext) {
        return false;
      }
      MultiModelOCLParser.IteratorVarListContext vars =
          scope.getRuleContext(MultiModelOCLParser.IteratorVarListContext.class, 0);
      if (vars != null && vars.ID().stream().anyMatch(id -> id.getText().equals(name))) {
        return true;
      }
      child = scope;
    }
    return false;
  }

  /**
   * The declaration of {@code name} in {@code let} that a use sees, or {@code null}. The evaluator
   * binds the variables one after another: the body ({@code useInInitializer == null}) sees all of
   * them, an initializer only those declared before it; a later declaration of the same name
   * shadows an earlier one.
   */
  private static MultiModelOCLParser.VariableDeclarationContext visibleDeclaration(
      MultiModelOCLParser.LetExpCSContext let, ParserRuleContext useInInitializer, String name) {
    MultiModelOCLParser.VariableDeclarationContext found = null;
    for (MultiModelOCLParser.VariableDeclarationContext declaration :
        let.variableDeclarations().variableDeclaration()) {
      if (useInInitializer != null && isAncestorOrSelf(declaration, useInInitializer)) {
        break;
      }
      if (declaration.varName.getText().equals(name)) {
        found = declaration;
      }
    }
    return found;
  }

  private static boolean isAncestorOrSelf(ParserRuleContext ancestor, ParserRuleContext node) {
    for (ParserRuleContext n = node; n != null; n = n.getParent()) {
      if (n == ancestor) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether the initializer of {@code declaration} is a guaranteed single value; memoized, and
   * {@code false} while it is being analysed (guards against cycles in malformed scoping).
   */
  private boolean singleInitializer(MultiModelOCLParser.VariableDeclarationContext declaration) {
    Boolean known = initializers.get(declaration);
    if (known != null) {
      return known;
    }
    initializers.put(declaration, false);
    boolean single = declaration.varInit != null && single(declaration.varInit);
    initializers.put(declaration, single);
    return single;
  }

  /**
   * Whether {@code step} reads a single-valued attribute that EMF never returns {@code null} for,
   * from the single model object {@code base}.
   */
  private boolean isNeverNullAttributeStep(
      MultiModelOCLParser.PrimaryExpCSContext base,
      MultiModelOCLParser.NavigationChainCSContext step) {
    if (!(step.navigationTargetCS() instanceof MultiModelOCLParser.PropertyNavContext property)) {
      return false;
    }
    Type baseType = baseType(base);
    if (baseType == null) {
      return false;
    }
    Type objectType = baseType.isSingleton() ? baseType.getElementType() : baseType;
    if (!objectType.isMetaclassType() || objectType.getEClass() == null) {
      return false;
    }
    EStructuralFeature feature =
        objectType
            .getEClass()
            .getEStructuralFeature(property.propertyAccess().propertyName.getText());
    return feature instanceof EAttribute attribute
        && !attribute.isMany()
        && NullableAttributes.isNeverNull(attribute);
  }

  /**
   * The static type of a navigation base: the type checker records it on the inner {@code self} or
   * variable node rather than on the {@code primaryExpCS} alternative.
   */
  private Type baseType(MultiModelOCLParser.PrimaryExpCSContext base) {
    Type type = nodeTypes.get(base);
    if (type != null) {
      return type;
    }
    if (base instanceof MultiModelOCLParser.SelfContext self) {
      return nodeTypes.get(self.selfExpCS());
    }
    if (base instanceof MultiModelOCLParser.VariableContext variable) {
      return nodeTypes.get(variable.variableExpCS());
    }
    return null;
  }

  private static boolean isGuaranteedSingleStep(MultiModelOCLParser.NavigationChainCSContext nav) {
    if (!(nav.navigationTargetCS() instanceof MultiModelOCLParser.OperationNavContext op)) {
      return false;
    }
    ParserRuleContext concrete = concreteOperation(op.operationCall());
    return concrete instanceof MultiModelOCLParser.SizeOpContext
        || concrete instanceof MultiModelOCLParser.CountOpContext
        || concrete instanceof MultiModelOCLParser.IncludesOpContext
        || concrete instanceof MultiModelOCLParser.ExcludesOpContext
        || concrete instanceof MultiModelOCLParser.IncludesAllOpContext
        || concrete instanceof MultiModelOCLParser.ExcludesAllOpContext
        || concrete instanceof MultiModelOCLParser.IsEmptyOpContext
        || concrete instanceof MultiModelOCLParser.NotEmptyOpContext
        || concrete instanceof MultiModelOCLParser.ForAllOpContext
        || concrete instanceof MultiModelOCLParser.ExistsOpContext
        || concrete instanceof MultiModelOCLParser.OneOpContext
        || concrete instanceof MultiModelOCLParser.IsUniqueOpContext;
  }

  private static ParserRuleContext concreteOperation(
      MultiModelOCLParser.OperationCallContext call) {
    if (call instanceof MultiModelOCLParser.CollectionOperationContext c) {
      return c.collectionOpCS();
    }
    if (call instanceof MultiModelOCLParser.IteratorOperationContext i) {
      return i.iteratorOpCS();
    }
    if (call instanceof MultiModelOCLParser.StringOperationContext s) {
      return s.stringOpCS();
    }
    if (call instanceof MultiModelOCLParser.TypeOperationContext t) {
      return t.typeOpCS();
    }
    return call;
  }
}
