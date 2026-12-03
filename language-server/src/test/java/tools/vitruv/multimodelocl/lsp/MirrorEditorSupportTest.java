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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.antlr.v4.runtime.tree.ParseTreeProperty;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.adapter.emf.MetamodelWrapper;
import tools.vitruv.multimodelocl.introspection.MirrorOperation;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Editor support for linguistic navigation (#31) beyond hovers: completion, go-to-definition and
 * syntax highlighting of the meta-level operations.
 */
class MirrorEditorSupportTest {

  private static final Path SPACEMISSION_ECORE =
      Path.of("../language/src/test/resources/test-metamodels/spaceMission.ecore");
  private static final Path TM_GRAMMAR =
      Path.of("../vscode-extension/syntaxes/multimodelocl.tmLanguage.json");

  /** The body goes on its own line: completion is suppressed on the {@code inv} header line. */
  private static final String HEADER = "context spaceMission::Spacecraft inv a:\n";

  private static final String GET =
      "self.introspect().eGet(self.introspect().eContainingFeature())";

  private MetamodelWrapper wrapper;
  private DocumentAnalyzer analyzer;

  @BeforeEach
  void setUp() throws IOException {
    wrapper = new MetamodelWrapper();
    wrapper.loadMetamodel(SPACEMISSION_ECORE);
    analyzer = new DocumentAnalyzer(wrapper);
  }

  /**
   * Completes right after {@code prefix + "."} in the document {@code prefix + "." + rest}; the
   * analysis is of the complete document, as in the editor after the last successful analysis.
   */
  private List<String> completeAfter(String prefix, String rest) {
    String text = HEADER + prefix + "." + rest;
    DocumentAnalysis analysis = analyzer.analyze(text);
    Position cursor = new Position(1, prefix.length() + 1);
    List<CompletionItem> items =
        new CompletionProvider(wrapper).getCompletions(text, cursor, analysis);
    List<String> names = new ArrayList<>();
    for (CompletionItem item : items) {
      names.add(item.getFilterText() != null ? item.getFilterText() : item.getLabel());
    }
    return names;
  }

  private static List<String> mirrorNames() {
    return MirrorOperations.mirrorOperationNames();
  }

  // ── Completion ────────────────────────────────────────────────────────────

  @Test
  void modelElementOffersIntrospect() {
    assertThat(completeAfter("self", "mass > 0")).contains("introspect", "mass");
  }

  @Test
  void collectionOfModelElementsOffersIntrospect() {
    assertThat(completeAfter("self.payloads", "size() > 0")).contains("introspect", "select");
  }

  @Test
  void mirrorOffersMetaLevelOperationsOnly() {
    List<String> names = completeAfter("self.introspect()", "eClass().name == \"x\"");

    assertThat(names).containsAll(mirrorNames()).doesNotContain("sum", "select", "mass");
  }

  @Test
  void collectionOfMirrorsOffersMetaLevelAndCollectionOperations() {
    List<String> names = completeAfter("self.introspect().eContents()", "size() > 0");

    assertThat(names).contains("eClass", "element", "size", "select").doesNotContain("introspect");
  }

  @Test
  void unknownValuesOfferCastFirstAndOnlyCastFreeOperations() {
    String text = HEADER + GET + ".size() > 0";
    DocumentAnalysis analysis = analyzer.analyze(text);
    Position cursor = new Position(1, GET.length() + 1);
    List<CompletionItem> items =
        new CompletionProvider(wrapper).getCompletions(text, cursor, analysis);

    assertThat(items)
        .extracting(CompletionItem::getFilterText)
        .containsAll(MirrorOperations.typeIndependentOperations())
        .doesNotContain("sum", "first", "includes", "eClass");
    CompletionItem cast =
        items.stream().filter(i -> "oclAsType".equals(i.getFilterText())).findFirst().orElseThrow();
    assertThat(cast.getSortText()).isNotNull();
    assertThat(
            items.stream()
                .filter(i -> !"oclAsType".equals(i.getFilterText()))
                .allMatch(
                    i ->
                        i.getSortText() != null
                            && i.getSortText().compareTo(cast.getSortText()) > 0))
        .as("oclAsType is listed first")
        .isTrue();
  }

  // ── Shorthand #…# (#33) ───────────────────────────────────────────────────

  @Test
  void openingHashOffersMirrorOperations() {
    String text = HEADER + "self.#eContainer()#.isEmpty()";
    DocumentAnalysis analysis = analyzer.analyze(text);
    Position cursor = new Position(1, "self.#".length());

    List<CompletionItem> items =
        new CompletionProvider(wrapper).getCompletions(text, cursor, analysis);

    assertThat(items)
        .extracting(i -> i.getFilterText() != null ? i.getFilterText() : i.getLabel())
        .containsAll(mirrorNames())
        .doesNotContain("mass", "introspect");
  }

  @Test
  void openingHashOnADataValueOffersNothing() {
    String text = HEADER + "self.mass.#eClass()#.isEmpty()";
    DocumentAnalysis analysis = analyzer.analyze(text);
    Position cursor = new Position(1, "self.mass.#".length());

    assertThat(new CompletionProvider(wrapper).getCompletions(text, cursor, analysis)).isEmpty();
  }

  @Test
  void insideTheShorthandStepsAreOnMirrors() {
    assertThat(completeAfter("self.#eContainer()", "eClass()#.isEmpty()"))
        .containsAll(mirrorNames())
        .doesNotContain("mass");
  }

  @Test
  void afterTheClosingHashTheResultCounts() {
    // self.#eContainer()# is the (optional) container element, not its mirror: no meta-level
    // operations any more, but the operations of an ordinary value
    List<String> names = completeAfter("self.#eContainer()#", "isEmpty()");

    assertThat(names).contains("isEmpty", "oclIsKindOf").doesNotContain("eClass", "element");
  }

  @Test
  void closingHashOpensNoPopup() {
    String text = HEADER + "self.#eContainer()#.isEmpty()";
    DocumentAnalysis analysis = analyzer.analyze(text);
    Position cursor = new Position(1, "self.#eContainer()#".length());

    assertThat(new CompletionProvider(wrapper).getCompletions(text, cursor, analysis)).isEmpty();
  }

  @Test
  void vscodeGrammarHighlightsTheShorthand() throws IOException {
    assertThat(Files.readString(TM_GRAMMAR)).contains("\"match\": \"#\"");
  }

  // ── Go-to-definition ──────────────────────────────────────────────────────

  @Test
  void mirrorJumpsToTheMirroredClass() {
    String text = HEADER + "self.mass > 0";
    DocumentAnalysis analysis = analyzer.analyze(text);
    EClass spacecraft = wrapper.resolveEClass("spaceMission", "Spacecraft");
    ParseTreeProperty<Type> types = new ParseTreeProperty<>();
    types.put(analysis.getTree(), Type.orderedSet(Type.mirror(Type.metaclassType(spacecraft))));
    DocumentAnalysis typed = new DocumentAnalysis(analysis.getTree(), types, List.of());

    Location location =
        new DefinitionProvider().getDefinition(new Position(1, "self.".length() + 1), typed);

    assertThat(location).isNotNull();
    assertThat(location.getUri()).endsWith("spaceMission.ecore");
    assertThat(location.getRange().getStart().getLine()).isPositive();
  }

  // ── Syntax highlighting (VS Code grammar) ─────────────────────────────────

  @Test
  void vscodeGrammarHighlightsAllMirrorOperations() throws IOException {
    String grammar = Files.readString(TM_GRAMMAR);
    List<String> names = new ArrayList<>(mirrorNames());
    names.add(MirrorOperations.INTROSPECT);

    assertThat(names)
        .allSatisfy(name -> assertThat(grammar).as(name).containsPattern("[|(]" + name + "[|)]"));
    assertThat(MirrorOperations.all()).extracting(MirrorOperation::name).isNotEmpty();
  }
}
