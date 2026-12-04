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
import java.nio.file.Path;
import java.util.List;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.adapter.emf.MetamodelWrapper;

/**
 * Editor support for {@code context {A, B}} (#34): completion on {@code self} offers only the
 * features every class has with the same type, and the hover explains the context list. Features of
 * different element types are covered by the type checker tests (ClassLevelOperationsTest).
 */
class ContextListEditorTest {

  private static final Path SPACEMISSION_ECORE =
      Path.of("../language/src/test/resources/test-metamodels/spaceMission.ecore");

  private MetamodelWrapper wrapper;
  private DocumentAnalyzer analyzer;

  @BeforeEach
  void setUp() throws IOException {
    wrapper = new MetamodelWrapper();
    wrapper.loadMetamodel(SPACEMISSION_ECORE);
    analyzer = new DocumentAnalyzer(wrapper);
  }

  private List<String> completeAfterSelf(String header) {
    String text = header + "\nself.name.size() > 0";
    DocumentAnalysis analysis = analyzer.analyze(text);
    List<CompletionItem> items =
        new CompletionProvider(wrapper)
            .getCompletions(text, new Position(1, "self.".length()), analysis);
    return items.stream().map(CompletionItem::getLabel).toList();
  }

  @Test
  void completionOffersSharedFeaturesOfTheSameType() {
    assertThat(completeAfterSelf("context {spaceMission::Payload, spaceMission::Astronaut} inv a:"))
        .contains("name")
        .doesNotContain("type", "rank");
  }

  @Test
  void completionHidesFeaturesNotEveryClassHas() {
    // Spacecraft.name is 0..1 (?String?), Payload.name 1..1 (!String!): not the same type either
    assertThat(
            completeAfterSelf("context {spaceMission::Spacecraft, spaceMission::Payload} inv a:"))
        .contains("oclType()")
        .doesNotContain("name", "mass", "payloads", "powerConsumption");
  }

  @Test
  void hoverOnSelfExplainsTheContextList() {
    String text =
        "context {spaceMission::Payload, spaceMission::Astronaut} inv a:\nself.name.size() > 0";
    Hover hover = new HoverProvider().getHover(new Position(1, 1), analyzer.analyze(text));

    assertThat(hover).isNotNull();
    assertThat(hover.getContents().getRight().getValue())
        .contains("Context list", "spaceMission::Payload", "spaceMission::Astronaut", "name");
  }
}
