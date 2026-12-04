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
import org.eclipse.lsp4j.SemanticTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.adapter.emf.MetamodelWrapper;

/**
 * The semantic tokens that color the Ecore meta-level (#31/#33): a shorthand {@code #…#} as a
 * whole, and a long-form chain from {@code introspect()} up to the step that leaves the meta-level.
 */
class MetaLevelTokensTest {

  private static final Path SPACEMISSION_ECORE =
      Path.of("../language/src/test/resources/test-metamodels/spaceMission.ecore");
  private static final Path EXTENSION = Path.of("../vscode-extension");
  private static final String HEADER = "context spaceMission::Spacecraft inv a:\n";

  private DocumentAnalyzer analyzer;

  @BeforeEach
  void setUp() throws IOException {
    MetamodelWrapper wrapper = new MetamodelWrapper();
    wrapper.loadMetamodel(SPACEMISSION_ECORE);
    analyzer = new DocumentAnalyzer(wrapper);
  }

  /** The texts of the meta-level tokens of the constraint body {@code body}, in order. */
  private List<String> metaTokens(String body) {
    String text = HEADER + body;
    SemanticTokens tokens = MetaLevelTokens.of(analyzer.analyze(text));
    return decode(text, tokens.getData());
  }

  /** The meta-level tokens of {@code body} that carry the {@code frame} modifier, in order. */
  private List<String> frameTokens(String body) {
    String text = HEADER + body;
    List<Integer> data = MetaLevelTokens.of(analyzer.analyze(text)).getData();
    List<String> all = decode(text, data);
    List<String> frames = new ArrayList<>();
    for (int i = 0; i < all.size(); i++) {
      if ((data.get(i * 5 + 4) & MetaLevelTokens.FRAME_BIT) != 0) {
        frames.add(all.get(i));
      }
    }
    return frames;
  }

  /** Decodes LSP semantic tokens (relative line, relative start, length, type, modifiers). */
  private static List<String> decode(String text, List<Integer> data) {
    String[] lines = text.split("\n", -1);
    List<String> texts = new ArrayList<>();
    int line = 0;
    int start = 0;
    for (int i = 0; i < data.size(); i += 5) {
      int deltaLine = data.get(i);
      line += deltaLine;
      start = deltaLine == 0 ? start + data.get(i + 1) : data.get(i + 1);
      texts.add(lines[line].substring(start, start + data.get(i + 2)));
      assertThat(data.get(i + 3)).as("token type").isZero();
    }
    return texts;
  }

  @Test
  void shorthandIsMarkedAsAWhole() {
    assertThat(metaTokens("self.#eContainer()#.isEmpty()"))
        .containsExactly(".", "#", "eContainer", "(", ")", "#");
  }

  /** The two '#' frame the shorthand: they carry the modifier, the steps inside do not. */
  @Test
  void hashesOfTheShorthandAreTheFrame() {
    assertThat(frameTokens("self.#eContainer()#.isEmpty()")).containsExactly("#", "#");
    assertThat(frameTokens("self.introspect().eContainer().element().isEmpty()")).isEmpty();
  }

  @Test
  void longFormIsMarkedFromIntrospectToElement() {
    assertThat(metaTokens("self.introspect().eContainer().element().isEmpty()"))
        .containsExactly(
            ".", "introspect", "(", ")", ".", "eContainer", "(", ")", ".", "element", "(", ")");
  }

  @Test
  void stepLeavingTheMetaLevelEndsTheMarking() {
    // eClass() leaves the meta-level (an ordinary Ecore object); .name is ordinary navigation
    assertThat(metaTokens("self.introspect().eClass().name == \"x\""))
        .containsExactly(".", "introspect", "(", ")", ".", "eClass", "(", ")");
  }

  @Test
  void stepsOnMirrorsIncludeTheirArgumentsAndBodies() {
    assertThat(metaTokens("self.introspect().eContents().select(m | true).element().isEmpty()"))
        .contains("select", "m", "|", "true", "element")
        .doesNotContain("isEmpty", "self");
  }

  @Test
  void shorthandInsideAnIteratorBody() {
    assertThat(metaTokens("self.payloads.forAll(p | p.#eContainer()#.notEmpty())"))
        .containsExactly(".", "#", "eContainer", "(", ")", "#");
  }

  @Test
  void tokensOnLaterLinesAreEncodedRelatively() {
    assertThat(metaTokens("self.mass > 0 and\n  self.#eClass().name# == \"Spacecraft\""))
        .containsExactly(".", "#", "eClass", "(", ")", ".", "name", "#");
  }

  @Test
  void ordinaryAndErroneousConstraintsHaveNoMetaLevel() {
    assertThat(metaTokens("self.mass > 0")).isEmpty();
    assertThat(metaTokens("self.mass.introspect().isEmpty()")).isEmpty();
  }

  @Test
  void vscodeExtensionColorsTheTokenType() throws IOException {
    String manifest = Files.readString(EXTENSION.resolve("package.json"));
    String theme = Files.readString(EXTENSION.resolve("themes/multimodelocl-dark.json"));

    assertThat(MetaLevelTokens.LEGEND.getTokenTypes()).containsExactly(MetaLevelTokens.META_LEVEL);
    assertThat(MetaLevelTokens.LEGEND.getTokenModifiers()).containsExactly(MetaLevelTokens.FRAME);
    String metaFrame = "\"" + MetaLevelTokens.META_LEVEL + "." + MetaLevelTokens.FRAME + "\"";
    assertThat(manifest)
        .contains("\"semanticTokenModifiers\"", "\"id\": \"" + MetaLevelTokens.FRAME + "\"")
        .contains(metaFrame)
        .contains("\"semanticTokenTypes\"", "\"id\": \"" + MetaLevelTokens.META_LEVEL + "\"")
        .contains("\"semanticTokenScopes\"");
    assertThat(theme)
        .contains(metaFrame)
        .contains("\"semanticTokenColors\"", "\"" + MetaLevelTokens.META_LEVEL + "\"");
  }
}
