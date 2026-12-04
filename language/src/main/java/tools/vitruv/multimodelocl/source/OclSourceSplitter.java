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

package tools.vitruv.multimodelocl.source;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.Vocabulary;
import org.antlr.v4.runtime.misc.Interval;
import tools.vitruv.multimodelocl.MultiModelOCLLexer;
import tools.vitruv.multimodelocl.MultiModelOCLParser;

/**
 * Splits an {@code .ocl} document into its constraint blocks ({@code inv}, {@code pre}, {@code
 * post}), each with the header of its context, and collects the document's syntax errors.
 *
 * <p>The split works on the lexer's tokens, so keywords inside string literals and comments never
 * start a block, and it does not depend on the document being free of syntax errors: a broken block
 * only breaks itself. Import declarations are blanked first, keeping the line count, so that all
 * positions refer to the original document.
 */
public final class OclSourceSplitter {

  private static final String BYTE_ORDER_MARK = "\uFEFF";

  /**
   * The text of an identifier. A block name is read by its text rather than its token type, so that
   * a name which is a reserved word of the expression language ({@code inv count: ...}, a syntax
   * error) is still reported as the block's name.
   */
  private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_]\\w*");

  private static final int INV = literalType("'inv'");
  private static final int PRE = literalType("'pre'");
  private static final int POST = literalType("'post'");
  private static final int COLON = literalType("':'");
  private static final int LPAREN = literalType("'('");
  private static final int RPAREN = literalType("')'");

  /**
   * The constraint blocks and syntax errors of a document.
   *
   * @param units the blocks in document order, including contexts without blocks
   * @param syntaxErrors the lexer and parser errors in the order they were found; the parser stops
   *     at the first input it cannot continue with, which is reported as {@code unexpected input}
   */
  public record SplitResult(List<ConstraintUnit> units, List<SourceDiagnostic> syntaxErrors) {

    /** Copies the lists so that the result stays immutable. */
    public SplitResult {
      units = List.copyOf(units);
      syntaxErrors = List.copyOf(syntaxErrors);
    }
  }

  private OclSourceSplitter() {}

  /**
   * Splits a document.
   *
   * @param content the content of an {@code .ocl} file
   * @return its constraint blocks and syntax errors
   */
  public static SplitResult split(String content) {
    return split(content, true);
  }

  private static SplitResult split(String content, boolean collectSyntaxErrors) {
    CharStream input = CharStreams.fromString(withoutImports(content));
    List<SourceDiagnostic> syntaxErrors = new ArrayList<>();
    BaseErrorListener collector =
        new BaseErrorListener() {
          @Override
          public void syntaxError(
              Recognizer<?, ?> recognizer,
              Object offendingSymbol,
              int line,
              int column,
              String message,
              RecognitionException exception) {
            syntaxErrors.add(new SourceDiagnostic(new SourcePosition(line, column), message));
          }
        };
    // the end of every stretch of text the lexer cannot tokenize; it stays part of its block
    List<Integer> unlexable = new ArrayList<>();
    BaseErrorListener unlexableCollector =
        new BaseErrorListener() {
          @Override
          public void syntaxError(
              Recognizer<?, ?> recognizer,
              Object offendingSymbol,
              int line,
              int column,
              String message,
              RecognitionException exception) {
            unlexable.add(((Lexer) recognizer).getInputStream().index());
          }
        };
    MultiModelOCLLexer lexer = new MultiModelOCLLexer(input);
    lexer.removeErrorListeners();
    lexer.addErrorListener(collector);
    lexer.addErrorListener(unlexableCollector);
    CommonTokenStream tokens = new CommonTokenStream(lexer);
    if (collectSyntaxErrors && (tokens.LT(1).getType() != Token.EOF || !syntaxErrors.isEmpty())) {
      collectParseErrors(tokens, collector, syntaxErrors);
    }
    // the rest of the document, after where the parser stopped, is tokenized without reporting
    lexer.removeErrorListener(collector);
    tokens.fill();
    return new SplitResult(units(input, tokens.getTokens(), unlexable), syntaxErrors);
  }

  /**
   * The constraint blocks of a document, without looking for syntax errors: only the tokens are
   * needed, so this is cheaper than {@link #split(String)} and suits a call per keystroke.
   *
   * @param content the content of an {@code .ocl} file
   * @return its constraint blocks in document order, including contexts without blocks
   */
  public static List<ConstraintUnit> unitsOf(String content) {
    return split(content, false).units();
  }

  /**
   * The first constraint block of a constraint text, e.g. the one a single compiled unit consists
   * of; contexts without blocks are skipped.
   *
   * @param constraint a constraint text, e.g. a {@link ConstraintUnit#text()}
   * @return the first block, with positions relative to {@code constraint}, or empty if there is
   *     none
   */
  public static Optional<ConstraintUnit> firstBlock(String constraint) {
    // only the tokens are needed: the parse for syntax errors is skipped
    return split(constraint, false).units().stream()
        .filter(unit -> unit.kind() != ConstraintUnit.Kind.EMPTY_CONTEXT)
        .findFirst();
  }

  /**
   * Removes a byte order mark at the start and import declarations, keeping the line count so that
   * positions stay valid; line breaks (any Unicode line break, including form feeds and line
   * separators) become {@code \n}, which the lexer counts and skips as whitespace.
   *
   * @param content the content of an {@code .ocl} file
   * @return the content with every import line emptied
   */
  public static String withoutImports(String content) {
    String text = content.startsWith(BYTE_ORDER_MARK) ? content.substring(1) : content;
    StringBuilder result = new StringBuilder();
    for (String line : text.split("\\R", -1)) {
      result.append(line.strip().startsWith("import ") ? "" : line).append('\n');
    }
    return result.toString();
  }

  private static void collectParseErrors(
      CommonTokenStream tokens, BaseErrorListener collector, List<SourceDiagnostic> errors) {
    MultiModelOCLParser parser = new MultiModelOCLParser(tokens);
    parser.removeErrorListeners();
    parser.addErrorListener(collector);
    parser.contextDeclCS();
    // the grammar does not require EOF, so the parser silently stops before unparsable input
    Token next = tokens.LT(1);
    if (next.getType() != Token.EOF) {
      errors.add(
          new SourceDiagnostic(
              new SourcePosition(next.getLine(), next.getCharPositionInLine()),
              "unexpected input '" + next.getText() + "'"));
    }
  }

  /** The units of the contexts in {@code tokens}; tokens before the first context are ignored. */
  private static List<ConstraintUnit> units(
      CharStream input, List<Token> tokens, List<Integer> unlexable) {
    List<ConstraintUnit> units = new ArrayList<>();
    int i = 0;
    while (!isEnd(tokens, i) && tokens.get(i).getType() != MultiModelOCLLexer.CONTEXT) {
      i++;
    }
    while (!isEnd(tokens, i)) {
      Token context = tokens.get(i);
      String contextType = contextType(tokens, i);
      int block = nextBoundary(tokens, i + 1);
      if (isEnd(tokens, block) || !isKeyword(tokens.get(block))) {
        String header = raw(input, context, tokens.get(block - 1), tokens.get(block), unlexable);
        Lines text = Lines.of(header, context.getLine());
        units.add(
            new ConstraintUnit(
                ConstraintUnit.Kind.EMPTY_CONTEXT,
                null,
                contextType,
                header.strip(),
                "",
                text.text(),
                text.lines(),
                null,
                null,
                position(context)));
        i = block;
        continue;
      }
      String header = input.getText(Interval.of(context.getStartIndex(), start(tokens.get(block))));
      Lines headerLines = Lines.of(header, context.getLine());
      while (!isEnd(tokens, block) && isKeyword(tokens.get(block))) {
        int next = nextBoundary(tokens, block + 1);
        String body =
            raw(input, tokens.get(block), tokens.get(next - 1), tokens.get(next), unlexable);
        units.add(unit(tokens, block, next, header, headerLines, body, contextType));
        block = next;
      }
      i = block;
    }
    return units;
  }

  private static ConstraintUnit unit(
      List<Token> tokens,
      int first,
      int end,
      String header,
      Lines headerLines,
      String body,
      String contextType) {
    Token keyword = tokens.get(first);
    Lines bodyLines = Lines.of(body, keyword.getLine());
    List<Integer> textLines = new ArrayList<>(headerLines.lines());
    textLines.addAll(bodyLines.lines());

    int afterName = first + 1;
    String name = null;
    if (afterName + 1 < end
        && IDENTIFIER.matcher(tokens.get(afterName).getText()).matches()
        && (tokens.get(afterName + 1).getType() == COLON
            || tokens.get(afterName + 1).getType() == LPAREN)) {
      name = tokens.get(afterName).getText();
      afterName++;
    }
    int severity = severityAnnotation(tokens, afterName, end);
    return new ConstraintUnit(
        kind(keyword),
        name,
        contextType,
        header.strip(),
        body,
        headerLines.text() + "\n" + bodyLines.text(),
        textLines,
        severity >= 0 ? tokens.get(severity + 1).getText() : null,
        severity >= 0 ? position(tokens.get(severity)) : null,
        position(keyword));
  }

  /**
   * The index of the first {@code @severity} annotation of a block whose name (if any) ends before
   * {@code from}, or -1: skips the parameter specification in parentheses and the colon, then reads
   * the annotations.
   */
  private static int severityAnnotation(List<Token> tokens, int from, int end) {
    int i = skipParameters(tokens, from, end);
    if (i >= end || tokens.get(i).getType() != COLON) {
      return -1;
    }
    return firstSeverity(tokens, i + 1, end);
  }

  /**
   * The index after the parameter specification in parentheses starting at {@code from}, or {@code
   * from} if there is none there.
   */
  private static int skipParameters(List<Token> tokens, int from, int end) {
    int i = from;
    if (i < end && tokens.get(i).getType() == LPAREN) {
      int depth = 0;
      do {
        depth += nestingChange(tokens.get(i).getType());
        i++;
      } while (i < end && depth > 0);
    }
    return i;
  }

  /** +1 for an opening, -1 for a closing parenthesis, else 0. */
  private static int nestingChange(int tokenType) {
    if (tokenType == LPAREN) {
      return 1;
    }
    return tokenType == RPAREN ? -1 : 0;
  }

  /**
   * The index of the first {@code @severity} annotation among the annotations starting at {@code
   * from}, or -1.
   */
  private static int firstSeverity(List<Token> tokens, int from, int end) {
    int i = from;
    while (i + 1 < end) {
      int type = tokens.get(i).getType();
      if (type == MultiModelOCLLexer.AT_SEVERITY
          && tokens.get(i + 1).getType() == MultiModelOCLLexer.ID) {
        return i;
      }
      if (type != MultiModelOCLLexer.AT_SEVERITY && type != MultiModelOCLLexer.AT_MESSAGE) {
        return -1;
      }
      i += 2;
    }
    return -1;
  }

  /**
   * The context type of the context declaration starting at {@code context}: {@code mm::Class} or
   * {@code Class} (also for an operation {@code Class::op(...)}), after an optional {@code name :}
   * prefix; {@code null} if malformed.
   */
  private static String contextType(List<Token> tokens, int context) {
    int i = context + 1;
    if (isType(tokens, i, MultiModelOCLLexer.ID) && isType(tokens, i + 1, COLON)) {
      i += 2;
    }
    if (i < tokens.size() && "{".equals(tokens.get(i).getText())) {
      return contextList(tokens, i);
    }
    if (!isType(tokens, i, MultiModelOCLLexer.ID)) {
      return null;
    }
    // "A::b(" is the operation b of the unqualified class A, as the grammar parses it
    if (isType(tokens, i + 1, MultiModelOCLLexer.COLONCOLON)
        && isType(tokens, i + 2, MultiModelOCLLexer.ID)
        && !isType(tokens, i + 3, LPAREN)) {
      return tokens.get(i).getText() + "::" + tokens.get(i + 2).getText();
    }
    return tokens.get(i).getText();
  }

  /**
   * A context list such as {@code {A, B}} (#34) whose opening brace is at {@code open}, normalized
   * to "{A, B}"; {@code null} if it is not closed.
   */
  private static String contextList(List<Token> tokens, int open) {
    StringBuilder text = new StringBuilder("{");
    for (int j = open + 1; j < tokens.size(); j++) {
      String token = tokens.get(j).getText();
      if ("}".equals(token)) {
        return text.append('}').toString();
      }
      int type = tokens.get(j).getType();
      if (type == INV || type == PRE || type == POST || type == MultiModelOCLLexer.CONTEXT) {
        return null; // not closed before the first block
      }
      text.append(token).append(",".equals(token) ? " " : "");
    }
    return null;
  }

  /** The index of the next {@code context}, block keyword or end of input from {@code i} on. */
  private static int nextBoundary(List<Token> tokens, int i) {
    int j = i;
    while (!isEnd(tokens, j)
        && tokens.get(j).getType() != MultiModelOCLLexer.CONTEXT
        && !isKeyword(tokens.get(j))) {
      j++;
    }
    return j;
  }

  private static boolean isEnd(List<Token> tokens, int i) {
    return i >= tokens.size() || tokens.get(i).getType() == Token.EOF;
  }

  private static boolean isType(List<Token> tokens, int i, int type) {
    return !isEnd(tokens, i) && tokens.get(i).getType() == type;
  }

  private static boolean isKeyword(Token token) {
    int type = token.getType();
    return type == INV || type == PRE || type == POST;
  }

  private static ConstraintUnit.Kind kind(Token keyword) {
    int type = keyword.getType();
    if (type == INV) {
      return ConstraintUnit.Kind.INV;
    }
    return type == PRE ? ConstraintUnit.Kind.PRE : ConstraintUnit.Kind.POST;
  }

  /**
   * The text from the start of {@code first} to the end of {@code last}, extended over text the
   * lexer could not tokenize before {@code boundary}, so that it stays visible to the compiler.
   */
  private static String raw(
      CharStream input, Token first, Token last, Token boundary, List<Integer> unlexable) {
    int end = last.getStopIndex();
    for (int index : unlexable) {
      if (index > end && index < boundary.getStartIndex()) {
        end = index;
      }
    }
    return input.getText(Interval.of(first.getStartIndex(), end));
  }

  /** The index of the last character before {@code token}. */
  private static int start(Token token) {
    return token.getStartIndex() - 1;
  }

  private static SourcePosition position(Token token) {
    return new SourcePosition(token.getLine(), token.getCharPositionInLine());
  }

  private static int literalType(String literal) {
    Vocabulary vocabulary = MultiModelOCLLexer.VOCABULARY;
    for (int type = 0; type <= vocabulary.getMaxTokenType(); type++) {
      if (literal.equals(vocabulary.getLiteralName(type))) {
        return type;
      }
    }
    throw new IllegalStateException("the grammar has no token " + literal);
  }

  /**
   * The lines of a text without blank and comment lines, joined with {@code \n} and stripped at
   * both ends, together with the document line of each.
   */
  private record Lines(String text, List<Integer> lines) {

    static Lines of(String raw, int firstLine) {
      List<String> kept = new ArrayList<>();
      List<Integer> lines = new ArrayList<>();
      String[] all = raw.split("\n", -1);
      for (int i = 0; i < all.length; i++) {
        String trimmed = all[i].strip();
        if (!trimmed.isEmpty() && !trimmed.startsWith("--")) {
          kept.add(all[i]);
          lines.add(firstLine + i);
        }
      }
      return new Lines(String.join("\n", kept).strip(), lines);
    }
  }
}
