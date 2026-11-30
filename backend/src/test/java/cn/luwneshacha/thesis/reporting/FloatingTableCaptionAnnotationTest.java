package cn.luwneshacha.thesis.reporting;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.Docx4jDocumentParser;
import cn.luwneshacha.thesis.document.DocxReader;
import cn.luwneshacha.thesis.rules.Applicability;
import cn.luwneshacha.thesis.rules.CheckResult;
import cn.luwneshacha.thesis.rules.ExecutionStatus;
import cn.luwneshacha.thesis.rules.Judgement;
import cn.luwneshacha.thesis.rules.RuleEngine;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;
import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.docx4j.wml.Document;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

class FloatingTableCaptionAnnotationTest {
  @TempDir Path directory;

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void reinspectionRemovesFalseTableCommentsAndRetainsOnlyRealAutomaticNumbering(boolean seq)
      throws Exception {
    Path original = fixture(seq);
    byte[] originalBytes = Files.readAllBytes(original);
    var reader = new DocxReader();
    var parser = new Docx4jDocumentParser();
    var originalParsed = parser.parse(reader.read(original));
    var floating = originalParsed.tables().get(1);
    var obsolete = List.of(new CheckResult("TAB-03", Applicability.APPLICABLE,
        ExecutionStatus.EXECUTED, Judgement.FAIL, "caption above table", null,
        "TABLE_CAPTION_BELOW", floating.source()),
        new CheckResult("TAB-05", Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
            Judgement.FAIL, "3-3", "3-2", "TABLE_NUMBER_SEQUENCE_MISMATCH", floating.captionSource()));
    Path alreadyMarked = directory.resolve("previously-marked.docx");
    var oldWrite = new CommentWriter().writeCopy(original, alreadyMarked,
        originalParsed.sourceSha256(), obsolete);
    assertTrue(oldWrite.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN));
    assertTrue(comments(alreadyMarked).contains("表题在表格下方"));
    assertTrue(comments(alreadyMarked).contains("本章表号不连续"));
    byte[] markedBytes = Files.readAllBytes(alreadyMarked);

    var raw = reader.read(alreadyMarked);
    var document = parser.parse(raw);
    var results = new RuleEngine().check(document, RuleSet.schoolV1());
    assertFalse(results.stream().anyMatch(result -> result.judgement() == Judgement.FAIL
        && (result.reasonCode().equals("TABLE_CAPTION_BELOW")
            || result.reasonCode().equals("TABLE_NUMBER_SEQUENCE_MISMATCH"))), results.toString());
    assertEquals(List.of("表3-1 前表", "表3-2 家长问卷调查基本情况", "续表3-2", "表3-3 后表"),
        document.tables().stream().map(table -> table.captionText()).toList());
    var automatic = results.stream().filter(result ->
        result.reasonCode().equals("AUTOMATIC_NUMBERING_FORBIDDEN")).toList();
    assertEquals(seq ? 1 : 0, automatic.size(), automatic.toString());
    if (seq) assertEquals(document.tables().get(1).captionSource().elementPath(),
        automatic.getFirst().source().elementPath());

    var official = AnnotationFindings.select(automatic);
    Path output = directory.resolve("reinspected.docx");
    var report = new CommentWriter().writeCopy(alreadyMarked, output, raw.sourceSha256(),
        official.representatives());
    assertTrue(report.outputWritten(), report.toString());
    assertEquals(seq ? 1 : 0, report.items().size(), report.toString());
    assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN));
    assertEquals(automatic.size(), official.match(report).size());
    String comments = comments(output);
    assertFalse(comments.contains("表题在表格下方"), comments);
    assertFalse(comments.contains("本章表号不连续"), comments);
    assertEquals(seq, comments.contains("此处使用了自动编号"), comments);

    var reread = parser.parse(reader.read(output));
    assertEquals(document.paragraphs().stream().map(paragraph -> paragraph.runs().stream()
        .map(run -> run.text()).reduce("", String::concat)).toList(),
        reread.paragraphs().stream().map(paragraph -> paragraph.runs().stream()
            .map(run -> run.text()).reduce("", String::concat)).toList());
    assertEquals(document.tables().stream().map(table -> List.of(table.captionText(),
        table.headerTexts(), table.columnWidthsTwips(), table.rows(), table.flowPosition())).toList(),
        reread.tables().stream().map(table -> List.of(table.captionText(),
            table.headerTexts(), table.columnWidthsTwips(), table.rows(), table.flowPosition())).toList());
    assertArrayEquals(originalBytes, Files.readAllBytes(original));
    assertArrayEquals(markedBytes, Files.readAllBytes(alreadyMarked));
  }

  private Path fixture(boolean seq) throws Exception {
    var pkg = WordprocessingMLPackage.createPackage();
    String title = seq ? run("表3-")
        + "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
        + "<w:r><w:instrText xml:space=\"preserve\"> SEQ 表3- \\* ARABIC </w:instrText></w:r>"
        + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>" + run("2")
        + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>" + run(" 家长问卷调查基本情况")
        : run("表3-2 家长问卷调查基本情况");
    String body = "<w:p><w:pPr><w:outlineLvl w:val=\"0\"/></w:pPr>" + run("第三章  调查") + "</w:p>"
        + paragraph("调查结果见表3-1、表3-2及表3-3。")
        + paragraph("表3-1 前表") + table(false, "前表数据") + paragraph("家长问卷调查结果如下。")
        + table(true, "父亲") + "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>" + title + "</w:p>"
        + table(true, "教师") + "<w:p><w:pPr><w:jc w:val=\"right\"/></w:pPr>"
        + run("续表3-2") + "</w:p>" + paragraph("接下来分析其他结果。")
        + paragraph("表3-3 后表") + table(false, "后表数据");
    pkg.getMainDocumentPart().setContents((Document) XmlUtils.unmarshalString(
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:body>" + body + "</w:body></w:document>"));
    Path source = directory.resolve("floating-source.docx");
    pkg.save(source.toFile());
    return source;
  }

  private static String table(boolean floating, String value) {
    return "<w:tbl><w:tblPr>" + (floating ? "<w:tblpPr w:horzAnchor=\"page\" "
        + "w:vertAnchor=\"text\" w:tblpX=\"1797\" w:tblpY=\"513\"/>" : "")
        + "</w:tblPr><w:tblGrid><w:gridCol w:w=\"2400\"/><w:gridCol w:w=\"2400\"/></w:tblGrid>"
        + "<w:tr><w:tc>" + paragraph("变量") + "</w:tc><w:tc>" + paragraph("人数") + "</w:tc></w:tr>"
        + "<w:tr><w:tc>" + paragraph(value) + "</w:tc><w:tc>" + paragraph("22")
        + "</w:tc></w:tr></w:tbl>";
  }

  private static String paragraph(String text) {
    return "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>" + run(text) + "</w:p>";
  }

  private static String run(String text) {
    return "<w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:eastAsia=\"宋体\"/>"
        + "<w:sz w:val=\"21\"/></w:rPr><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
  }

  private static String comments(Path path) throws Exception {
    try (var zip = new ZipFile(path.toFile())) {
      var part = zip.getEntry("word/comments.xml");
      return part == null ? "" : new String(zip.getInputStream(part).readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
