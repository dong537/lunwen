package cn.luwneshacha.thesis.reporting;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.Docx4jDocumentParser;
import cn.luwneshacha.thesis.document.DocxReader;
import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.document.ParsedDocument;
import cn.luwneshacha.thesis.rendering.RenderedLayoutEvidence;
import cn.luwneshacha.thesis.rules.CheckResult;
import cn.luwneshacha.thesis.rules.Judgement;
import cn.luwneshacha.thesis.rules.RuleEngine;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.docx4j.openpackaging.parts.WordprocessingML.NumberingDefinitionsPart;
import org.docx4j.wml.Document;
import org.docx4j.wml.Numbering;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

class ChapterPaginationAnnotationTest {
  private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  private static final String PREVIOUS = "前置部分最后一段";
  private static final String BODY = "本章正文内容";
  @TempDir Path temp;

  @ParameterizedTest
  @ValueSource(strings = {"第一章　绪论", "第一章绪论", "第三章　改进灰色关联分析及因子筛选", "第三章改进灰色关联分析及因子筛选"})
  void samePageFirstAndLaterChaptersProduceCommentsOnTheOriginalHeading(String title) throws Exception {
    Fixture fixture = fixture(title, false);
    assertChapterCandidate(fixture.document(), title);
    var findings = pageFindings(fixture.document(), syntheticLayout(fixture.document().sourceSha256(),
        title, 1, false));

    assertAnnotatedHeading(fixture, title, findings);
  }

  @Test
  void automaticChapterNumberDoesNotExtendTheOriginalCommentRange() throws Exception {
    String title = "改进灰色关联分析及因子筛选";
    Fixture fixture = fixture(title, true);
    String renderedHeading = "第3章 " + title;
    assertChapterCandidate(fixture.document(), renderedHeading);
    var findings = pageFindings(fixture.document(), syntheticLayout(fixture.document().sourceSha256(),
        renderedHeading, 1, false));

    assertAnnotatedHeading(fixture, title, findings);
  }

  @Test
  void bareChineseAutomaticChapterNumberUsesTheActualRenderedLabel() throws Exception {
    String title = "实验结果";
    Fixture fixture = fixture(title, new NumberingFormat("chineseCounting", "%1", 4), false);
    assertEquals(1, fixture.document().chapterBreaks().size());
    ParagraphModel heading = fixture.document().paragraphs().get(1);
    assertTrue(heading.automaticNumberingActive());
    assertEquals("四", heading.numberingLabel());
    assertEquals(title, text(heading), "DOCX 正文不应混入手动章号");
    var findings = pageFindings(fixture.document(), syntheticLayout(fixture.document().sourceSha256(),
        "四 " + title, 1, false));

    assertAnnotatedHeading(fixture, title, findings);
  }

  @Test
  void hiddenEdgeCharactersDoNotPreventMatchingOrBecomePartOfTheCommentRange() throws Exception {
    String title = "第三章　改进灰色关联分析及因子筛选";
    String original = "\uFEFF" + title + "\uFEFF";
    Fixture fixture = fixture(List.of("\uFEFF", title.substring(0, 3), title.substring(3), "\uFEFF"), null, false);
    assertChapterCandidate(fixture.document(), title);
    assertEquals(original, text(fixture.document().paragraphs().get(1)));
    var findings = pageFindings(fixture.document(), syntheticLayout(fixture.document().sourceSha256(),
        title, 1, false));

    assertAnnotatedHeading(fixture, original, title, 1, findings);
  }

  @Test
  void firstChapterWithAnExplicitBreakDoesNotRequireRenderedEvidence() throws Exception {
    String title = "第一章　绪论";
    Fixture fixture = fixture(title, null, true);
    assertChapterCandidate(fixture.document(), title);
    assertTrue(fixture.document().chapterBreaks().getFirst().explicitBreak());
    var findings = pageFindings(fixture.document(), null);

    assertTrue(findings.isEmpty(), findings.toString());
    assertNoAnnotation(fixture, findings);
  }

  @ParameterizedTest
  @ValueSource(strings = {"第一章　绪论", "第三章改进灰色关联分析及因子筛选"})
  void naturalNewPageWithoutAnExplicitBreakDoesNotProduceAHardError(String title) throws Exception {
    Fixture fixture = fixture(title, false);
    assertChapterCandidate(fixture.document(), title);
    assertFalse(fixture.document().chapterBreaks().getFirst().explicitBreak());
    var findings = pageFindings(fixture.document(), syntheticLayout(fixture.document().sourceSha256(),
        title, 2, false));

    assertTrue(findings.isEmpty(), findings.toString());
    assertNoAnnotation(fixture, findings);
  }

  @ParameterizedTest
  @CsvSource({
      "第一章　绪论,MISSING",
      "第一章　绪论,HASH_MISMATCH",
      "第一章　绪论,AMBIGUOUS",
      "第三章改进灰色关联分析及因子筛选,MISSING",
      "第三章改进灰色关联分析及因子筛选,HASH_MISMATCH",
      "第三章改进灰色关联分析及因子筛选,AMBIGUOUS"
  })
  void missingMismatchedOrAmbiguousLayoutRemainsReviewAndIsNotAnnotated(String title, String evidence)
      throws Exception {
    Fixture fixture = fixture(title, false);
    assertChapterCandidate(fixture.document(), title);
    RenderedLayoutEvidence layout = switch (evidence) {
      case "MISSING" -> null;
      case "HASH_MISMATCH" -> syntheticLayout("different-source-sha256", title, 1, false);
      case "AMBIGUOUS" -> syntheticLayout(fixture.document().sourceSha256(), title, 1, true);
      default -> throw new IllegalArgumentException(evidence);
    };
    var findings = pageFindings(fixture.document(), layout);

    assertEquals(1, findings.size(), findings.toString());
    assertEquals(Judgement.REVIEW, findings.getFirst().judgement());
    assertEquals("CHAPTER_PAGE_BREAK_REVIEW", findings.getFirst().reasonCode());
    assertNoAnnotation(fixture, findings);
  }

  private void assertAnnotatedHeading(Fixture fixture, String title, List<CheckResult> findings)
      throws Exception {
    assertAnnotatedHeading(fixture, title, title, 0, findings);
  }

  private void assertAnnotatedHeading(Fixture fixture, String original, String selection, int selectionStart,
      List<CheckResult> findings) throws Exception {
    assertEquals(1, findings.size(), findings.toString());
    CheckResult finding = findings.getFirst();
    assertEquals(Judgement.FAIL, finding.judgement());
    assertEquals("CHAPTER_NOT_NEW_PAGE_RENDERED", finding.reasonCode());
    assertEquals("word/document.xml", finding.source().partName());
    assertEquals(fixture.document().paragraphs().get(1).source().elementPath(), finding.source().elementPath());
    assertEquals(selectionStart, finding.source().start());
    assertEquals(selectionStart + selection.length(), finding.source().end(),
        "批注范围只包括标题原文，不包括自动章号或隐藏边界字符");
    var selected = AnnotationFindings.select(findings);
    assertEquals(1, selected.representatives().size());
    Path output = temp.resolve("annotated.docx");

    AnnotationReport report = new CommentWriter().writeCopy(fixture.source(), output,
        fixture.document().sourceSha256(), selected.representatives());

    assertTrue(report.outputWritten(), report.items().toString());
    assertEquals(1, report.items().size(), report.items().toString());
    assertEquals(AnnotationStatus.WRITTEN, report.items().getFirst().status(), report.items().toString());
    assertEquals(finding.source(), report.items().getFirst().source());
    assertEquals(1, selected.match(report).size());
    var document = readXml(output, "word/document.xml");
    var comments = readXml(output, "word/comments.xml");
    assertEquals(1, comments.getElementsByTagNameNS(W, "comment").getLength());
    String comment = comments.getDocumentElement().getTextContent();
    assertTrue(comment.contains("段前分页"), comment);
    assertTrue(comment.contains("新页"), comment);
    assertEquals(1, document.getElementsByTagNameNS(W, "commentRangeStart").getLength());
    assertEquals(1, document.getElementsByTagNameNS(W, "commentRangeEnd").getLength());
    assertEquals(1, document.getElementsByTagNameNS(W, "commentReference").getLength());
    Element start = (Element) document.getElementsByTagNameNS(W, "commentRangeStart").item(0);
    Element end = (Element) document.getElementsByTagNameNS(W, "commentRangeEnd").item(0);
    Element reference = (Element) document.getElementsByTagNameNS(W, "commentReference").item(0);
    Element storedComment = (Element) comments.getElementsByTagNameNS(W, "comment").item(0);
    String id = start.getAttributeNS(W, "id");
    assertEquals(id, end.getAttributeNS(W, "id"));
    assertEquals(id, reference.getAttributeNS(W, "id"));
    assertEquals(id, storedComment.getAttributeNS(W, "id"));
    Element paragraph = (Element) start.getParentNode();
    assertEquals(original, visibleText(paragraph));
    assertEquals(selection, anchoredText(paragraph, id));
    var reread = new Docx4jDocumentParser().parse(new DocxReader().read(output));
    assertEquals(List.of(PREVIOUS, original, BODY), reread.paragraphs().stream()
        .map(ChapterPaginationAnnotationTest::text).toList());
    Element originalBody = bodyWithoutAnnotationMarkup(fixture.source());
    Element annotatedBody = bodyWithoutAnnotationMarkup(output);
    assertTrue(originalBody.isEqualNode(annotatedBody),
        "除批注标记、高亮与元素间 XML 缩进之外，正文结构、属性与格式必须保持原样"
            + "\n原文：" + xml(originalBody) + "\n批注稿：" + xml(annotatedBody));
    assertArrayEquals(fixture.sourceBytes(), Files.readAllBytes(fixture.source()));
  }

  private void assertNoAnnotation(Fixture fixture, List<CheckResult> findings) throws Exception {
    var selected = AnnotationFindings.select(findings);
    assertTrue(selected.representatives().isEmpty());
    Path output = temp.resolve("unannotated.docx");
    var report = new CommentWriter().writeCopy(fixture.source(), output, fixture.document().sourceSha256(),
        selected.representatives());
    assertFalse(report.outputWritten(), report.items().toString());
    assertTrue(report.items().isEmpty(), report.items().toString());
    assertFalse(Files.exists(output));
    assertArrayEquals(fixture.sourceBytes(), Files.readAllBytes(fixture.source()));
  }

  private static void assertChapterCandidate(ParsedDocument document, String title) {
    assertTrue(document.tableInventoryComplete());
    assertTrue(document.equationInventoryComplete());
    assertTrue(document.imageInventoryComplete());
    assertEquals(List.of(title), document.chapterBreaks().stream().map(chapter -> chapter.text()).toList());
  }

  private static List<CheckResult> pageFindings(ParsedDocument document, RenderedLayoutEvidence layout) {
    return new RuleEngine(layout).check(document, RuleSet.schoolV1()).stream()
        .filter(result -> "PAGE-03".equals(result.ruleId())).toList();
  }

  // Synthetic geometry tests the rule and annotation contract; it is not a renderer acceptance test.
  private static RenderedLayoutEvidence syntheticLayout(String sourceSha256, String heading,
      int headingPage, boolean duplicateHeading) {
    var lines = new ArrayList<RenderedLayoutEvidence.TextLine>();
    lines.add(line(1, 600, PREVIOUS));
    lines.add(line(headingPage, headingPage == 1 ? 650 : 70, heading));
    if (duplicateHeading) lines.add(line(2, 70, heading));
    return new RenderedLayoutEvidence(new RenderedLayoutEvidence.Provenance("available", sourceSha256,
        "synthetic-pdf-sha256", "synthetic-layout-fixture", "test", "2026-11-30T00:00:00Z", null, 2), lines);
  }

  private static RenderedLayoutEvidence.TextLine line(int page, double y, String text) {
    return new RenderedLayoutEvidence.TextLine(page, y, List.of(new RenderedLayoutEvidence.Glyph(text, 40)));
  }

  private Fixture fixture(String title, boolean automaticNumbering) throws Exception {
    return fixture(title, automaticNumbering ? new NumberingFormat("decimal", "第%1章", 3) : null, false);
  }

  private Fixture fixture(String title, NumberingFormat format, boolean explicitPageBreak) throws Exception {
    int split = Math.min(3, title.length());
    return fixture(List.of(title.substring(0, split), title.substring(split)), format, explicitPageBreak);
  }

  private Fixture fixture(List<String> titleRuns, NumberingFormat format, boolean explicitPageBreak) throws Exception {
    var pkg = WordprocessingMLPackage.createPackage();
    String numbering = format != null
        ? "<w:numPr><w:ilvl w:val='0'/><w:numId w:val='1'/></w:numPr>" : "";
    String pageBreak = explicitPageBreak ? "<w:pageBreakBefore/>" : "";
    String headingRuns = titleRuns.stream().map(ChapterPaginationAnnotationTest::run).reduce("", String::concat);
    pkg.getMainDocumentPart().setContents((Document) XmlUtils.unmarshalString(
        "<w:document xmlns:w='" + W + "'><w:body>" + paragraph(PREVIOUS)
            + "<w:p><w:pPr><w:outlineLvl w:val='0'/><w:jc w:val='center'/>" + numbering + pageBreak + "</w:pPr>"
            + headingRuns + "</w:p>"
            + paragraph(BODY) + "<w:sectPr><w:pgSz w:w='11906' w:h='16838'/>"
            + "<w:pgMar w:top='1474' w:right='1474' w:bottom='1474' w:left='1474'/>"
            + "</w:sectPr></w:body></w:document>"));
    if (format != null) {
      var definitions = new NumberingDefinitionsPart();
      definitions.setContents((Numbering) XmlUtils.unmarshalString("<w:numbering xmlns:w='" + W + "'>"
          + "<w:abstractNum w:abstractNumId='0'><w:lvl w:ilvl='0'><w:start w:val='" + format.start() + "'/>"
          + "<w:numFmt w:val='" + format.numFmt() + "'/><w:lvlText w:val='" + format.lvlText()
          + "'/><w:suff w:val='space'/>"
          + "</w:lvl></w:abstractNum><w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num>"
          + "</w:numbering>"));
      pkg.getMainDocumentPart().addTargetPart(definitions);
    }
    Path source = temp.resolve("source.docx");
    pkg.save(source.toFile());
    byte[] bytes = Files.readAllBytes(source);
    var document = new Docx4jDocumentParser().parse(new DocxReader().read(source));
    return new Fixture(source, bytes, document);
  }

  private static String paragraph(String text) {
    return "<w:p><w:pPr><w:spacing w:line='360'/></w:pPr>" + run(text) + "</w:p>";
  }

  private static String run(String text) {
    return "<w:r><w:rPr><w:rFonts w:ascii='Times New Roman' w:eastAsia='黑体'/>"
        + "<w:sz w:val='32'/></w:rPr><w:t xml:space='preserve'>" + text + "</w:t></w:r>";
  }

  private static String text(ParagraphModel paragraph) {
    return paragraph.runs().stream().map(run -> run.text()).reduce("", String::concat);
  }

  private static org.w3c.dom.Document readXml(Path source, String part) throws Exception {
    try (var zip = new ZipFile(source.toFile())) {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      return factory.newDocumentBuilder().parse(zip.getInputStream(zip.getEntry(part)));
    }
  }

  private static Element bodyWithoutAnnotationMarkup(Path source) throws Exception {
    var document = readXml(source, "word/document.xml");
    for (String name : List.of("commentRangeStart", "commentRangeEnd", "commentReference", "highlight")) {
      var matches = document.getElementsByTagNameNS(W, name);
      var remove = new ArrayList<Node>();
      for (int index = 0; index < matches.getLength(); index++) {
        Node node = matches.item(index);
        remove.add(name.equals("commentReference") ? node.getParentNode() : node);
      }
      for (Node node : remove) node.getParentNode().removeChild(node);
    }
    Element body = (Element) document.getElementsByTagNameNS(W, "body").item(0);
    removeFormattingWhitespace(body);
    return body;
  }

  private static void removeFormattingWhitespace(Element element) {
    boolean hasElementChildren = false;
    for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling())
      if (child instanceof Element) hasElementChildren = true;
    if (!hasElementChildren) return;
    // A run can be rebuilt during highlighting. Its XML indentation is not Word text in w:t.
    for (Node child = element.getFirstChild(); child != null; ) {
      Node next = child.getNextSibling();
      if (child instanceof Element nested) removeFormattingWhitespace(nested);
      else if (child.getNodeType() == Node.TEXT_NODE && child.getTextContent().isBlank())
        element.removeChild(child);
      child = next;
    }
  }

  private static String xml(Node node) throws Exception {
    var transformer = TransformerFactory.newInstance().newTransformer();
    transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
    var output = new StringWriter();
    transformer.transform(new DOMSource(node), new StreamResult(output));
    return output.toString();
  }

  private static String visibleText(Element element) {
    StringBuilder text = new StringBuilder();
    var nodes = element.getElementsByTagNameNS(W, "t");
    for (int index = 0; index < nodes.getLength(); index++) text.append(nodes.item(index).getTextContent());
    return text.toString();
  }

  private static String anchoredText(Element paragraph, String id) {
    StringBuilder text = new StringBuilder();
    collectAnchoredText(paragraph, id, new boolean[]{false}, text);
    return text.toString();
  }

  private static void collectAnchoredText(Node node, String id, boolean[] active, StringBuilder text) {
    if (node instanceof Element element && W.equals(element.getNamespaceURI())) {
      if ("commentRangeStart".equals(element.getLocalName()) && id.equals(element.getAttributeNS(W, "id")))
        active[0] = true;
      else if ("commentRangeEnd".equals(element.getLocalName()) && id.equals(element.getAttributeNS(W, "id")))
        active[0] = false;
      else if ("t".equals(element.getLocalName()) && active[0]) text.append(element.getTextContent());
    }
    for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling())
      collectAnchoredText(child, id, active, text);
  }

  private record Fixture(Path source, byte[] sourceBytes, ParsedDocument document) {}

  private record NumberingFormat(String numFmt, String lvlText, int start) {}
}
