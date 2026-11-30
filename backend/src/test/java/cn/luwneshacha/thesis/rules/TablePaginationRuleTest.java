package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.Docx4jDocumentParser;
import cn.luwneshacha.thesis.document.DocxReader;
import cn.luwneshacha.thesis.document.ParsedDocument;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.rendering.RenderedLayoutEvidence;
import cn.luwneshacha.thesis.reporting.AnnotationFindings;
import cn.luwneshacha.thesis.reporting.AnnotationStatus;
import cn.luwneshacha.thesis.reporting.CommentWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.docx4j.wml.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Real DOCX structure and annotation path; rendered text geometry is deliberately synthetic. */
class TablePaginationRuleTest {
  @TempDir Path temp;
  private static final List<List<String>> ROWS = List.of(
      List.of("2022-01", "6.26"), List.of("2022-02", "6.29"),
      List.of("2022-03", "6.31"));

  @Test
  void missingContinuationLabelIsDetectedEvenWhenTheHeaderRepeats() throws Exception {
    var source = fixture("", ROWS, true);
    var document = parse(source);
    var layout = layout(document, List.of(line(1, 650, "表1-1 月度数据"),
        line(1, 675, "时间 数值"), line(1, 700, "2022-01 6.26"),
        line(1, 810, "1"), line(2, 32, "学校页眉"),
        line(2, 75, "时间 数值"), line(2, 100, "2022-02 6.29"),
        line(2, 125, "2022-03 6.31")));

    var findings = continuationFailures(document, layout);

    assertEquals(1, findings.size(), findings.toString());
    var finding = findings.getFirst();
    assertEquals("TABLE_CONTINUATION_LABEL_MISSING", finding.reasonCode());
    assertTrue(finding.actual().contains("第2页"), finding.toString());
    assertTrue(finding.expected().contains("续表1-1"), finding.toString());
    var rowParagraph = document.paragraphs().stream().filter(paragraph -> paragraph.runs()
        .stream().map(RunModel::text).reduce("", String::concat).equals("2022-02"))
        .findFirst().orElseThrow();
    assertEquals(rowParagraph.source(), finding.source());
    assertEquals(new RuleRun("TAB-08", "TableRuleModule", 1, 1, 0, null),
        continuationRun(new TableRuleModule(layout).evaluate(document, RuleSet.schoolV1())));
  }

  @Test
  void anOrphanedOriginalHeaderStillProvesTheTableContinuesOnTheNextPage() throws Exception {
    var document = parse(fixture("", ROWS, true));
    var layout = layout(document, List.of(line(1, 720, "表1-1 月度数据"),
        line(1, 745, "时间 数值"), line(2, 75, "时间 数值"),
        line(2, 100, "2022-01 6.26"), line(2, 125, "2022-02 6.29"),
        line(2, 150, "2022-03 6.31")));

    assertEquals("TABLE_CONTINUATION_LABEL_MISSING",
        continuationFailures(document, layout).getFirst().reasonCode());
  }

  @Test
  void requiresTheMarkerOnEveryContinuationPage() throws Exception {
    var document = parse(fixture("", ROWS, true));
    var layout = layout(document, List.of(line(1, 650, "表1-1 月度数据"),
        line(1, 675, "时间 数值"), line(1, 700, "2022-01 6.26"),
        line(2, 75, "续表1-1"), line(2, 100, "时间 数值"),
        line(2, 125, "2022-02 6.29"), line(3, 75, "时间 数值"),
        line(3, 100, "2022-03 6.31")));

    var findings = continuationFailures(document, layout);
    assertEquals(1, findings.size(), findings.toString());
    assertTrue(findings.getFirst().actual().contains("第3页"), findings.toString());
  }

  @Test
  void anExplicitContinuationTableMustAlsoBeCheckedWhenItContinuesAgain() throws Exception {
    var document = parse(fixture("", ROWS, true, "续表1-1"));
    var evidence = layout(document, List.of(
        line(1, 100, "表1-1 月度数据"), line(1, 125, "时间 数值"),
        line(1, 150, "2021-12 6.20"), line(2, 75, "续表1-1"),
        line(2, 100, "时间 数值"), line(2, 125, "2022-01 6.26"),
        line(3, 75, "时间 数值"), line(3, 100, "2022-02 6.29"),
        line(3, 125, "2022-03 6.31")));

    var findings = continuationFailures(document, evidence);

    assertEquals(1, findings.size(), findings.toString());
    assertEquals("TABLE_CONTINUATION_LABEL_MISSING", findings.getFirst().reasonCode());
    assertTrue(findings.getFirst().actual().contains("第3页"), findings.toString());
    assertEquals(new RuleRun("TAB-08", "TableRuleModule", 3, 3, 0, null),
        continuationRun(new TableRuleModule(evidence).evaluate(document, RuleSet.schoolV1())));
  }

  @Test
  void aContinuationMarkerDoesNotReplaceTheRepeatedHeader() throws Exception {
    var document = parse(fixture("", ROWS, false));
    var layout = layout(document, List.of(line(1, 650, "表1-1 月度数据"),
        line(1, 675, "时间 数值"), line(1, 700, "2022-01 6.26"),
        line(2, 75, "续表1-1"), line(2, 100, "2022-02 6.29"),
        line(2, 125, "2022-03 6.31")));

    var findings = continuationFailures(document, layout);
    assertEquals(1, findings.size(), findings.toString());
    assertEquals("TABLE_CONTINUATION_REPEATED_HEADER_MISSING", findings.getFirst().reasonCode());
  }

  @Test
  void completeContinuationAndSinglePageTablesHaveNoMissingMarkerFailure() throws Exception {
    var document = parse(fixture("", ROWS, true));
    for (var lines : List.of(
        List.of(line(1, 650, "表1-1 月度数据"), line(1, 675, "时间 数值"),
            line(1, 700, "2022-01 6.26"), line(2, 75, "续表1-1"),
            line(2, 100, "时间 数值"), line(2, 125, "2022-02 6.29"),
            line(2, 150, "2022-03 6.31")),
        List.of(line(1, 75, "表1-1 月度数据"), line(1, 100, "时间 数值"),
            line(1, 125, "2022-01 6.26"), line(1, 150, "2022-02 6.29"),
            line(1, 175, "2022-03 6.31")))) {
      var layout = layout(document, lines);
      assertTrue(continuationFailures(document, layout).isEmpty());
      assertEquals(0, continuationRun(new TableRuleModule(layout)
          .evaluate(document, RuleSet.schoolV1())).unknownCount());
    }
  }

  @Test
  void repeatHeaderXmlAloneAndAMismatchedRenderNeverProvePagination() throws Exception {
    var document = parse(fixture("", ROWS, true));
    var wrongSource = new RenderedLayoutEvidence(new RenderedLayoutEvidence.Provenance(
        "available", "another-source", "pdf", "test", "1", "2026-11-30", null, 2),
        crossingLines());
    for (var engine : List.of(new TableRuleModule(), new TableRuleModule(wrongSource))) {
      var evaluated = engine.evaluate(document, RuleSet.schoolV1());
      assertEquals(new RuleRun("TAB-08", "TableRuleModule", 1, 0, 1, null),
          continuationRun(evaluated));
      assertTrue(evaluated.results().stream().noneMatch(result -> result.ruleId().equals("TAB-08")
          && result.judgement() == Judgement.FAIL));
    }
  }

  @Test
  void incompleteRepeatedOutOfOrderAndSplitRowsCannotProveContinuation() throws Exception {
    var document = parse(fixture("", ROWS, true));
    var complete = crossingLines();
    var absentRow = new ArrayList<>(complete);
    absentRow.removeLast();
    var repeatedRow = new ArrayList<>(complete);
    repeatedRow.add(line(3, 75, "2022-02 6.29"));
    var repeatedCaption = new ArrayList<>(complete);
    repeatedCaption.add(line(3, 75, "表1-1 月度数据"));
    var reversed = new ArrayList<>(complete);
    reversed.set(4, line(2, 125, "2022-03 6.31"));
    reversed.set(5, line(2, 150, "2022-02 6.29"));
    var split = new ArrayList<>(complete);
    split.set(4, line(2, 125, "2022-02"));
    split.add(line(3, 75, "6.29"));
    for (var lines : List.of(absentRow, repeatedRow, repeatedCaption, reversed, split)) {
      var evidence = layout(document, lines);
      assertTrue(continuationFailures(document, evidence).isEmpty(), lines.toString());
      assertEquals(1, continuationRun(new TableRuleModule(evidence)
          .evaluate(document, RuleSet.schoolV1())).unknownCount(), lines.toString());
    }
  }

  @Test
  void invalidGeometryCannotCreateAMissingMarkerFailure() throws Exception {
    var document = parse(fixture("", ROWS, true));
    for (var invalid : List.of(line(2, Double.NaN, "2022-02 6.29"),
        line(0, 125, "2022-02 6.29"), line(4, 125, "2022-02 6.29"),
        new RenderedLayoutEvidence.TextLine(2, 125,
            List.of(new RenderedLayoutEvidence.Glyph("2022-02 6.29", Double.NaN))))) {
      var lines = new ArrayList<>(crossingLines());
      lines.set(4, invalid);
      var evidence = layout(document, lines);
      assertTrue(continuationFailures(document, evidence).isEmpty(), invalid.toString());
      assertEquals(1, continuationRun(new TableRuleModule(evidence)
          .evaluate(document, RuleSet.schoolV1())).unknownCount());
    }
  }

  @Test
  void detachedLabelsAndHeadersCannotBeBorrowedAcrossOtherContent() throws Exception {
    var document = parse(fixture("", ROWS, true));
    for (var boundary : List.of(
        List.of(line(2, 75, "续表1-1"), line(2, 100, "时间 数值"),
            line(2, 125, "无关表格或正文")),
        List.of(line(2, 75, "时间 数值"), line(2, 100, "无关表格或正文")),
        List.of(line(2, 75, "续表1-1"), line(2, 100, "无关表格或正文")),
        List.of(line(2, 75, "时间 数值"), line(2, 100, "续表1-1")))) {
      var lines = new ArrayList<>(crossingLines().subList(0, 3));
      lines.addAll(boundary);
      lines.add(line(2, 150, "2022-02 6.29"));
      lines.add(line(2, 175, "2022-03 6.31"));
      var evidence = layout(document, lines);

      assertEquals(1, continuationRun(new TableRuleModule(evidence)
          .evaluate(document, RuleSet.schoolV1())).unknownCount(), boundary.toString());
      assertTrue(continuationFailures(document, evidence).isEmpty(), boundary.toString());
    }
  }

  @Test
  void floatingAndMergedTablesDoNotBorrowOrdinaryTableGeometry() throws Exception {
    for (String properties : List.of(
        "<w:tblpPr w:vertAnchor=\"page\" w:horzAnchor=\"page\" w:tblpX=\"0\" w:tblpY=\"0\"/>",
        "<w:tblCaption w:val=\"merged-fixture\"/>")) {
      var document = parse(fixture(properties, ROWS, true));
      var evidence = layout(document, crossingLines());
      assertTrue(continuationFailures(document, evidence).isEmpty());
      assertEquals(1, continuationRun(new TableRuleModule(evidence)
          .evaluate(document, RuleSet.schoolV1())).unknownCount());
    }
  }

  @Test
  void aMissingMarkerCommentNamesTheTableAndPageAndPreservesTheTable() throws Exception {
    Path source = fixture("", ROWS, true);
    var raw = new DocxReader().read(source);
    var document = new Docx4jDocumentParser().parse(raw);
    var findings = continuationFailures(document, layout(document, crossingLines()));
    assertEquals(1, findings.size(), findings.toString());
    var official = AnnotationFindings.select(findings).representatives();
    Path target = temp.resolve("table-pagination-marked.docx");

    var report = new CommentWriter().writeCopy(source, target, raw.sourceSha256(), official);

    assertTrue(report.outputWritten(), report.toString());
    assertEquals(1, report.items().size());
    assertEquals(AnnotationStatus.WRITTEN, report.items().getFirst().status());
    try (var zip = new ZipFile(target.toFile())) {
      String comments = new String(zip.getInputStream(zip.getEntry("word/comments.xml"))
          .readAllBytes(), StandardCharsets.UTF_8);
      assertTrue(comments.contains("续表1-1"), comments);
      assertTrue(comments.contains("第2页"), comments);
      assertFalse(comments.contains("表头和原表不一致"), comments);
    }
    var reread = parse(target);
    assertEquals(document.tables().getFirst().headerTexts(), reread.tables().getFirst().headerTexts());
    assertEquals(document.tables().getFirst().dataRowTexts(), reread.tables().getFirst().dataRowTexts());
    assertEquals(document.tables().getFirst().rows(), reread.tables().getFirst().rows());
  }

  @Test
  void missingMarkerAndHeaderAtTheSameRowBothSurviveFormalAnnotation() throws Exception {
    Path source = fixture("", ROWS, false);
    byte[] original = java.nio.file.Files.readAllBytes(source);
    var raw = new DocxReader().read(source);
    var document = new Docx4jDocumentParser().parse(raw);
    var evidence = layout(document, List.of(line(1, 650, "表1-1 月度数据"),
        line(1, 675, "时间 数值"), line(1, 700, "2022-01 6.26"),
        line(2, 100, "2022-02 6.29"), line(2, 125, "2022-03 6.31")));
    var failures = continuationFailures(document, evidence);
    assertEquals(2, failures.size(), failures.toString());
    assertEquals(failures.getFirst().source(), failures.getLast().source());
    var selected = AnnotationFindings.select(failures);
    assertEquals(2, selected.representatives().size());
    Path output = temp.resolve("missing-marker-and-header-marked.docx");

    var report = new CommentWriter().writeCopy(source, output, raw.sourceSha256(),
        selected.representatives());

    assertTrue(report.outputWritten(), report.toString());
    assertEquals(2, report.items().size());
    assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN));
    assertEquals(2, selected.match(report).size(), "Every original failure keeps its recorded outcome");
    try (var zip = new ZipFile(output.toFile())) {
      String comments = new String(zip.getInputStream(zip.getEntry("word/comments.xml"))
          .readAllBytes(), StandardCharsets.UTF_8);
      assertEquals(1, comments.split("<w:comment ", -1).length - 1,
          "The existing writer combines both suggestions at the same anchor: " + comments);
      assertTrue(comments.contains("补写“续表1-1”"), comments);
      assertTrue(comments.contains("重复原表表头"), comments);
      assertFalse(comments.contains("表头和原表不一致"), comments);
    }
    assertEquals(document.tables().getFirst().dataRowTexts(),
        parse(output).tables().getFirst().dataRowTexts());
    org.junit.jupiter.api.Assertions.assertArrayEquals(original,
        java.nio.file.Files.readAllBytes(source));
  }

  private Path fixture(String properties, List<List<String>> rows, boolean repeatHeader)
      throws Exception {
    return fixture(properties, rows, repeatHeader, "表1-1 月度数据");
  }

  private Path fixture(String properties, List<List<String>> rows, boolean repeatHeader,
      String caption) throws Exception {
    var pkg = WordprocessingMLPackage.createPackage();
    StringBuilder body = new StringBuilder(paragraph("第一章  绪论")
        + paragraph("月度结果见表1-1。"));
    if (caption.startsWith("续表")) {
      body.append(paragraph("表1-1 月度数据"))
          .append("<w:tbl><w:tblGrid><w:gridCol w:w=\"2400\"/>"
              + "<w:gridCol w:w=\"2400\"/></w:tblGrid><w:tr>")
          .append(cell("时间", false)).append(cell("数值", false))
          .append("</w:tr><w:tr>").append(cell("2021-12", false))
          .append(cell("6.20", false)).append("</w:tr></w:tbl>");
    }
    body.append(paragraph(caption));
    body.append("<w:tbl><w:tblPr>").append(properties)
        .append("</w:tblPr><w:tblGrid><w:gridCol w:w=\"2400\"/><w:gridCol w:w=\"2400\"/>"
            + "</w:tblGrid><w:tr>")
        .append(repeatHeader ? "<w:trPr><w:tblHeader/></w:trPr>" : "")
        .append(cell("时间", false)).append(cell("数值", false)).append("</w:tr>");
    for (int index = 0; index < rows.size(); index++) {
      body.append("<w:tr>");
      for (int column = 0; column < rows.get(index).size(); column++)
        body.append(cell(rows.get(index).get(column), properties.contains("merged-fixture")
            && index == 0 && column == 0));
      body.append("</w:tr>");
    }
    body.append("</w:tbl><w:sectPr/>");
    pkg.getMainDocumentPart().setContents((Document) XmlUtils.unmarshalString(
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:body>" + body + "</w:body></w:document>"));
    Path source = temp.resolve("table-source.docx");
    pkg.save(source.toFile());
    return source;
  }

  private static String cell(String text, boolean merged) {
    return "<w:tc>" + (merged ? "<w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr>" : "")
        + paragraph(text) + "</w:tc>";
  }

  private static String paragraph(String text) {
    return "<w:p><w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r></w:p>";
  }

  private static ParsedDocument parse(Path path) throws Exception {
    return new Docx4jDocumentParser().parse(new DocxReader().read(path));
  }

  private static List<CheckResult> continuationFailures(ParsedDocument document,
      RenderedLayoutEvidence layout) {
    return new RuleEngine(layout).check(document, RuleSet.schoolV1()).stream()
        .filter(result -> result.ruleId().equals("TAB-08") && result.judgement() == Judgement.FAIL)
        .toList();
  }

  private static RuleRun continuationRun(RuleModule.Evaluation evaluation) {
    return evaluation.ruleRuns().stream().filter(run -> run.ruleId().equals("TAB-08"))
        .findFirst().orElseThrow();
  }

  private static RenderedLayoutEvidence layout(ParsedDocument document,
      List<RenderedLayoutEvidence.TextLine> lines) {
    return new RenderedLayoutEvidence(new RenderedLayoutEvidence.Provenance("available",
        document.sourceSha256(), "pdf", "synthetic-test-only", "1", "2026-11-30", null, 3), lines);
  }

  private static List<RenderedLayoutEvidence.TextLine> crossingLines() {
    return List.of(line(1, 650, "表1-1 月度数据"), line(1, 675, "时间 数值"),
        line(1, 700, "2022-01 6.26"), line(2, 75, "时间 数值"),
        line(2, 125, "2022-02 6.29"), line(2, 150, "2022-03 6.31"));
  }

  private static RenderedLayoutEvidence.TextLine line(int page, double y, String text) {
    return new RenderedLayoutEvidence.TextLine(page, y,
        List.of(new RenderedLayoutEvidence.Glyph(text, 40)));
  }
}
