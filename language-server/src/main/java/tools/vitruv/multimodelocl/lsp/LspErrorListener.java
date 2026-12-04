/* ******************************************************************************
 * Copyright (c) 2026 Max Oesterle
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/

package tools.vitruv.multimodelocl.lsp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import org.antlr.v4.runtime.Token;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import tools.vitruv.multimodelocl.analysis.OclAnalysis;
import tools.vitruv.multimodelocl.analysis.SyntaxError;
import tools.vitruv.multimodelocl.common.EditDistance;

/**
 * Converts the lexer and parser errors of an {@link OclAnalysis} to LSP {@link Diagnostic} objects,
 * suggesting a keyword where the offending token looks like a misspelled one. ANTLR reports 1-based
 * lines; LSP uses 0-based — the conversion is applied here.
 */
final class LspErrorListener {

  private static final Logger LOG = Logger.getLogger(LspErrorListener.class.getName());

  /** OCL structure keywords users might mistype — checked for "did you mean?" suggestions. */
  private static final List<String> OCL_KEYWORDS =
      List.of(
          "context", "inv", "self", "implies", "and", "or", "xor", "not", "if", "then", "else",
          "endif", "let", "in", "null", "true", "false");

  private final List<Diagnostic> diagnostics = new ArrayList<>();

  /**
   * Adds the diagnostic for a lexer or parser error.
   *
   * @param error the error
   */
  @SuppressWarnings("java:S3776")
  void add(SyntaxError error) {
    Token offendingSymbol = error.offendingToken();
    int line = error.line();
    int charPositionInLine = error.column();
    String msg = error.message();

    // ANTLR: line is 1-based → LSP: 0-based.
    int lspLine = Math.max(0, line - 1);
    int lspStart = Math.max(0, charPositionInLine);

    // Try to produce a better message when the offending token looks like a keyword typo.
    String suggestion = null;
    int lspEnd = lspStart + 1;

    if (offendingSymbol != null) {
      Token tok = offendingSymbol;
      String text = tok.getText();
      lspEnd = lspStart + Math.max(1, text.length());

      if (!text.equals("<EOF>") && text.chars().allMatch(Character::isLetterOrDigit)) {
        String lower = text.toLowerCase(Locale.ROOT);
        String best =
            OCL_KEYWORDS.stream()
                .min(
                    java.util.Comparator.comparingInt(
                        k -> EditDistance.damerauLevenshtein(lower, k)))
                .orElse(null);
        int dist = best == null ? Integer.MAX_VALUE : EditDistance.damerauLevenshtein(lower, best);
        int threshold = EditDistance.editThreshold(text.length());

        // dist 0: the token is the keyword itself, just in the wrong place
        if (dist > 0 && dist <= threshold) {
          msg = "Unknown keyword '" + text + "' — did you mean '" + best + "'?";
          suggestion = best;
        }
      }
    }

    Position start = new Position(lspLine, lspStart);
    Position end = new Position(lspLine, lspEnd);

    Diagnostic diag =
        new Diagnostic(new Range(start, end), msg, DiagnosticSeverity.Error, "multimodelocl");
    if (suggestion != null) {
      diag.setData(suggestion); // enables Quick Fix replacement in OCLTextDocumentService
    }
    diagnostics.add(diag);
    final int capLine = lspLine;
    final int capStart = lspStart;
    final int capEnd = lspEnd;
    final String capMsg = msg;
    LOG.fine(
        () ->
            String.format(
                "[OCL-LS] DIAG syntax-error   L%d:C%d → L%d:C%d  %s",
                capLine, capStart, capLine, capEnd, capMsg));
  }

  List<Diagnostic> getDiagnostics() {
    return diagnostics;
  }
}
