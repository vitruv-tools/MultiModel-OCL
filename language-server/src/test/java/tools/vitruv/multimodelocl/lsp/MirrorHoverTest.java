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
import org.antlr.v4.runtime.tree.ParseTreeProperty;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.vitruv.multimodelocl.adapter.emf.MetamodelWrapper;
import tools.vitruv.multimodelocl.introspection.MirrorOperation;
import tools.vitruv.multimodelocl.introspection.MirrorOperations;
import tools.vitruv.multimodelocl.types.Type;

/**
 * Hovers that explain linguistic navigation (#31): what a mirror is, which meta-level operations
 * exist, and why {@code eGet(f)} results must be cast with {@code oclAsType(T)}.
 */
class MirrorHoverTest {

  private static final Path SPACEMISSION_ECORE =
      Path.of("../language/src/test/resources/test-metamodels/spaceMission.ecore");

  private static final String GET =
      "self.introspect().eGet(self.introspect().eContainingFeature())";

  private DocumentAnalyzer analyzer;
  private HoverProvider provider;

  @BeforeEach
  void setUp() throws IOException {
    MetamodelWrapper wrapper = new MetamodelWrapper();
    wrapper.loadMetamodel(SPACEMISSION_ECORE);
    analyzer = new DocumentAnalyzer(wrapper);
    provider = new HoverProvider();
  }

  private String hoverAt(String body, String token) {
    String text = "context spaceMission::Spacecraft inv a: " + body;
    DocumentAnalysis analysis = analyzer.analyze(text);
    int idx = text.indexOf(token);
    assertThat(idx).as("token '%s'", token).isNotNegative();
    return markdown(provider.getHover(new Position(0, idx + 1), analysis));
  }

  private String typeHover(Type type) {
    String text = "context spaceMission::Spacecraft inv a: self.mass > 0";
    DocumentAnalysis analysis = analyzer.analyze(text);
    ParseTreeProperty<Type> types = new ParseTreeProperty<>();
    types.put(analysis.getTree(), type);
    DocumentAnalysis typed = new DocumentAnalysis(analysis.getTree(), types, List.of());
    return markdown(provider.getHover(new Position(0, text.indexOf("mass") + 1), typed));
  }

  private static String markdown(Hover hover) {
    assertThat(hover).isNotNull();
    return hover.getContents().getRight().getValue();
  }

  // ── Operation docs ────────────────────────────────────────────────────────

  @Test
  void everyMirrorOperationIsDocumented() {
    assertThat(OclOperationDocs.lookup(MirrorOperations.INTROSPECT)).isPresent();
    assertThat(OclOperationDocs.lookup(MirrorOperations.ELEMENT)).isPresent();
    assertThat(MirrorOperations.all())
        .extracting(MirrorOperation::name)
        .allSatisfy(name -> assertThat(OclOperationDocs.lookup(name)).as(name).isPresent());
  }

  @Test
  void eGetHoverExplainsTheMandatoryCast() {
    String md = hoverAt(GET + ".size() > 0", "eGet");

    assertThat(md)
        .contains("eGet(feature : ecore::EStructuralFeature)")
        .contains("runtime")
        .contains("oclAsType")
        .contains("m.eGet(f).oclAsType(String)")
        .contains("ecore::EReference")
        .contains("without cast");
  }

  @Test
  void introspectHoverExplainsMirrorsAndHowToLeave() {
    String md = hoverAt("self.introspect().eClass().name == \"x\"", "introspect");

    assertThat(md).contains("Mirror(").contains("read-only").contains("element()");
  }

  @Test
  void elementHoverExplainsLeavingTheMetaLevel() {
    String md = hoverAt("self.introspect().element().mass > 0", "element");

    assertThat(md).contains("element()").contains("model level");
  }

  @Test
  void whitelistedOperationHoverShowsSignatureAndResultType() {
    String md = hoverAt("self.introspect().eContents().size() > 0", "eContents");

    assertThat(md).contains("eContents()").contains("Mirror(ecore::EObject)");
  }

  @Test
  void oclAsTypeHoverMentionsEGetResults() {
    String md = hoverAt(GET + ".oclAsType(String).size() > 0", "oclAsType");

    assertThat(md).contains("eGet");
  }

  // ── Type cards ────────────────────────────────────────────────────────────

  @Test
  void unknownTypeCardExplainsCastAndAllowedOperations() {
    String md = typeHover(Type.bag(Type.UNKNOWN));

    assertThat(md)
        .startsWith("**Type:** `{{Unknown}}`")
        .contains("only known at runtime")
        .contains("oclAsType(T)")
        .contains("`size()`")
        .contains("`oclIsKindOf()`");
  }

  @Test
  void mirrorTypeCardListsMetaLevelOperations() {
    Type mirror = Type.mirror(Type.metaclassType(EcorePackage.Literals.EOBJECT));

    String md = typeHover(mirror);

    assertThat(md)
        .startsWith("**Type:** `Mirror(ecore::EObject)`")
        .contains("read-only")
        .contains("`eClass()`")
        .contains("`eGet(feature : ecore::EStructuralFeature)`")
        .contains("`element()`");
  }

  @Test
  void collectionOfMirrorsGetsMirrorCard() {
    Type mirrors = Type.orderedSet(Type.mirror(Type.metaclassType(EcorePackage.Literals.EOBJECT)));

    assertThat(typeHover(mirrors)).contains("read-only").contains("`element()`");
  }

  // ── Shorthand #…# (#33) ───────────────────────────────────────────────────

  @Test
  void bothHashesOfTheShorthandExplainIt() {
    String text = "context spaceMission::Spacecraft inv a: self.#eContainer()#.isEmpty()";
    DocumentAnalysis analysis = analyzer.analyze(text);

    String opening = markdown(provider.getHover(new Position(0, text.indexOf('#')), analysis));
    String closing = markdown(provider.getHover(new Position(0, text.lastIndexOf('#')), analysis));

    assertThat(opening).contains("introspect()", "element()", "cannot be nested");
    assertThat(closing).isEqualTo(opening);
  }
}
