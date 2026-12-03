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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.ParseTreeProperty;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.eclipse.lsp4j.SemanticTokens;
import org.eclipse.lsp4j.SemanticTokensLegend;
import tools.vitruv.multimodelocl.MultiModelOCLLexer;
import tools.vitruv.multimodelocl.MultiModelOCLParser;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Semantic tokens that make the change to the Ecore meta-level visible (linguistic navigation,
 * #31/#33): every token of a shorthand {@code #…#}, and of a long-form chain from {@code
 * introspect()} up to and including the step that leaves the meta-level ({@code element()} or an
 * operation that yields an Ecore object or a plain value, such as {@code eClass()}), gets the token
 * type {@value #META_LEVEL}. The VS Code extension gives it a color of its own.
 *
 * <p>A navigation step is on the meta-level if it is {@code introspect()} or its receiver holds
 * mirrors, as typed by the type checker; arguments and iterator bodies of such a step are part of
 * it. Untyped or erroneous chains get no tokens.
 */
final class MetaLevelTokens {

  /** The semantic token type of everything on the meta-level. */
  static final String META_LEVEL = "metaLevel";

  /**
   * The modifier of the two {@code #} of a shorthand {@code x.#…#}: they frame the navigation on
   * the meta-level and are colored apart from the steps inside.
   */
  static final String FRAME = "frame";

  /** The bit of {@link #FRAME} in the encoded modifiers (its index in the legend). */
  static final int FRAME_BIT = 1;

  /** The legend announced to the client: a single token type and the frame modifier. */
  static final SemanticTokensLegend LEGEND =
      new SemanticTokensLegend(List.of(META_LEVEL), List.of(FRAME));

  /** How deep to look through single-rule wrapper nodes for a recorded type. */
  private static final int TYPE_LOOKUP_DEPTH = 6;

  private final ParseTreeProperty<Type> nodeTypes;

  /** The meta-level tokens found so far, by token index (a token is reported once). */
  private final Map<Integer, Token> tokens = new LinkedHashMap<>();

  private MetaLevelTokens(ParseTreeProperty<Type> nodeTypes) {
    this.nodeTypes = nodeTypes;
  }

  /**
   * Computes the semantic tokens of a document.
   *
   * @param analysis the last analysis of the document, or {@code null}
   * @return the encoded tokens; empty if there is no typed analysis
   */
  static SemanticTokens of(DocumentAnalysis analysis) {
    if (analysis == null || analysis.getTree() == null || analysis.getNodeTypes() == null) {
      return new SemanticTokens(List.of());
    }
    MetaLevelTokens collector = new MetaLevelTokens(analysis.getNodeTypes());
    collector.walk(analysis.getTree());
    return new SemanticTokens(encode(new ArrayList<>(collector.tokens.values())));
  }

  // ==================== Finding the meta-level ====================

  private void walk(ParseTree node) {
    if (node instanceof MultiModelOCLParser.PrimaryWithNavContext ctx) {
      chain(typeOf(ctx.base), ctx.navigationChainCS());
    } else if (node instanceof MultiModelOCLParser.PrefixedQualifiedContext ctx) {
      chain(nodeTypes.get(ctx), ctx.navigationChainCS());
    }
    // a '#…#' step is marked as a whole by chain(); chains in its arguments are walked below
    for (int i = 0; i < node.getChildCount(); i++) {
      walk(node.getChild(i));
    }
  }

  /** Marks the steps of {@code chain} that are on the meta-level. */
  private void chain(Type baseType, List<MultiModelOCLParser.NavigationChainCSContext> chain) {
    Type receiver = baseType;
    for (MultiModelOCLParser.NavigationChainCSContext step : chain) {
      Type result = step.AT_PRE() != null ? receiver : typeOf(step);
      if ((step.metaNavigationCS() != null || isIntrospect(step) || isMirrorValued(receiver))
          && result != Type.ERROR) {
        mark(step);
      }
      receiver = result;
    }
  }

  private boolean isIntrospect(MultiModelOCLParser.NavigationChainCSContext step) {
    return step.navigationTargetCS() instanceof MultiModelOCLParser.OperationNavContext op
        && op.operationCall() instanceof MultiModelOCLParser.UnknownOperationContext call
        && MirrorOperations.INTROSPECT.equals(call.unknownOpCS().opName.getText());
  }

  private static boolean isMirrorValued(Type type) {
    if (type == null) {
      return false;
    }
    Type member = type;
    while (member.isExplicitCollectionType() && member.getElementType() != member) {
      member = member.getElementType();
    }
    return member.isMirrorType();
  }

  /**
   * The type the type checker recorded for {@code node}, looking through wrapper nodes (a step
   * records its type on its target or on the operation inside it).
   */
  private Type typeOf(ParseTree node) {
    ParseTree current = node;
    for (int depth = 0; current != null && depth < TYPE_LOOKUP_DEPTH; depth++) {
      Type type = nodeTypes.get(current);
      if (type != null) {
        return type;
      }
      current = firstRuleChild(current);
    }
    return null;
  }

  private static ParseTree firstRuleChild(ParseTree node) {
    for (int i = 0; i < node.getChildCount(); i++) {
      if (node.getChild(i) instanceof ParserRuleContext child) {
        return child;
      }
    }
    return null;
  }

  /** Marks every token of {@code node}. */
  private void mark(ParseTree node) {
    if (node instanceof TerminalNode terminal) {
      Token token = terminal.getSymbol();
      if (token.getType() != Token.EOF && token.getTokenIndex() >= 0) {
        tokens.putIfAbsent(token.getTokenIndex(), token);
      }
      return;
    }
    for (int i = 0; i < node.getChildCount(); i++) {
      mark(node.getChild(i));
    }
  }

  // ==================== Encoding ====================

  /**
   * Encodes tokens as LSP semantic tokens: per token the line and start delta to the previous
   * token, its length, the token type (always 0) and the modifiers ({@link #FRAME} for a {@code #},
   * else none). Tokens spanning lines are left out (clients need not support multi-line tokens).
   */
  private static List<Integer> encode(List<Token> found) {
    found.sort(
        Comparator.comparingInt(Token::getLine).thenComparingInt(Token::getCharPositionInLine));
    List<Integer> data = new ArrayList<>();
    int previousLine = 0;
    int previousStart = 0;
    for (Token token : found) {
      String text = token.getText();
      if (text == null || text.isEmpty() || text.indexOf('\n') >= 0) {
        continue;
      }
      int line = token.getLine() - 1;
      int start = token.getCharPositionInLine();
      data.add(line - previousLine);
      data.add(line == previousLine ? start - previousStart : start);
      data.add(text.length());
      data.add(0);
      data.add(token.getType() == MultiModelOCLLexer.HASH ? FRAME_BIT : 0);
      previousLine = line;
      previousStart = start;
    }
    return data;
  }
}
