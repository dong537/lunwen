package cn.luwneshacha.thesis.reporting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.Docx4jDocumentParser;
import cn.luwneshacha.thesis.document.DocxReader;
import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.report.RuleDescriptions;
import cn.luwneshacha.thesis.rules.Judgement;
import cn.luwneshacha.thesis.rules.RuleEngine;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipFile;
import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.docx4j.wml.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LowerHeadingMarkerAnnotationTest {
  @TempDir Path temp;

  @ParameterizedTest
  @ValueSource(strings = {"（2）水泵功能测试", "（2）、水泵功能测试", "（12）水泵功能测试"})
  void fullWidthBracketsAcceptTheActualNumberWithOrWithoutAComma(String title) throws Exception {
    var parsed = new Docx4jDocumentParser().parse(new DocxReader().read(fixture(title)));
    var results = new RuleEngine().check(parsed, RuleSet.schoolV1());
    var markers = results.stream().filter(result -> result.ruleId().equals("HEAD-05-MARKER")).toList();

    assertEquals(1, markers.size(), results.toString());
    assertEquals(Judgement.PASS, markers.getFirst().judgement(), markers.toString());
    assertEquals(title, markers.getFirst().actual());
    assertTrue(AnnotationFindings.select(results).representatives().stream()
        .noneMatch(result -> result.ruleId().equals("HEAD-05-MARKER")), results.toString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"(2)水泵功能测试", "(2)、水泵功能测试", "(12)水泵功能测试"})
  void realEngineCommentExplainsHalfWidthBracketsWithoutRenumberingTheHeading(String title)
      throws Exception {
    Path source = fixture(title);
    var raw = new DocxReader().read(source);
    var parsed = new Docx4jDocumentParser().parse(raw);
    var results = new RuleEngine().check(parsed, RuleSet.schoolV1());
    var findings = AnnotationFindings.select(results).representatives().stream()
        .filter(result -> result.ruleId().equals("HEAD-05-MARKER")).toList();

    assertEquals(1, findings.size(), results.toString());
    var finding = findings.getFirst();
    assertEquals(Judgement.FAIL, finding.judgement());
    assertEquals("LOWER_HEADING_MARKER_MISMATCH", finding.reasonCode());
    assertEquals(title, finding.actual());
    assertEquals(0, finding.source().start());
    assertEquals(title.length(), finding.source().end());

    Path target = temp.resolve("lower-heading-annotated.docx");
    var report = new CommentWriter().writeCopy(source, target, raw.sourceSha256(), findings);
    assertTrue(report.outputWritten(), report.toString());
    assertEquals(1, report.items().size());
    assertEquals(AnnotationStatus.WRITTEN, report.items().getFirst().status());
    String correctedTitle = title.replace('(', '（').replace(')', '）');
    try (var zip = new ZipFile(target.toFile())) {
      String comments = new String(zip.getInputStream(zip.getEntry("word/comments.xml"))
          .readAllBytes(), StandardCharsets.UTF_8);
      assertTrue(comments.contains("全角括号"), comments);
      assertTrue(comments.contains(correctedTitle), comments);
      assertTrue(comments.contains(RuleDescriptions.suggestion(finding)), comments);
      assertFalse(comments.contains("（1）标题"), comments);
      assertFalse(comments.contains("不要加顿号"), comments);
    }
    var reread = new Docx4jDocumentParser().parse(new DocxReader().read(target));
    assertEquals(parsed.paragraphs().stream().map(LowerHeadingMarkerAnnotationTest::text).toList(),
        reread.paragraphs().stream().map(LowerHeadingMarkerAnnotationTest::text).toList());
  }

  @Test
  void incorrectPunctuationStillFailsTheMarkerRule() throws Exception {
    var parsed = new Docx4jDocumentParser().parse(new DocxReader().read(fixture("（2）.水泵功能测试")));
    var results = new RuleEngine().check(parsed, RuleSet.schoolV1());

    assertTrue(results.stream().anyMatch(result -> result.ruleId().equals("HEAD-05-MARKER")
        && result.judgement() == Judgement.FAIL
        && result.reasonCode().equals("LOWER_HEADING_MARKER_MISMATCH")), results.toString());
  }

  @Test
  void proseEnumerationIsNotPromotedToALowerHeading() throws Exception {
    var parsed = new Docx4jDocumentParser().parse(new DocxReader().read(fixture("（2）这是普通列举说明。")));
    var results = new RuleEngine().check(parsed, RuleSet.schoolV1());

    assertTrue(results.stream().noneMatch(result -> result.ruleId().startsWith("HEAD-05")),
        results.toString());
  }

  private Path fixture(String title) throws Exception {
    var pkg = WordprocessingMLPackage.createPackage();
    String body = "<w:p><w:pPr><w:outlineLvl w:val=\"0\"/><w:jc w:val=\"center\"/></w:pPr>"
        + run("第一章  绪论", "黑体", 32) + "</w:p><w:p/>"
        + "<w:p><w:pPr><w:ind w:firstLineChars=\"200\"/>"
        + "<w:spacing w:line=\"360\" w:lineRule=\"auto\"/></w:pPr>"
        + run(title.substring(0, 2), "宋体", 24)
        + run(title.substring(2), "宋体", 24) + "</w:p>";
    pkg.getMainDocumentPart().setContents((Document) XmlUtils.unmarshalString(
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:body>" + body + "</w:body></w:document>"));
    Path source = temp.resolve("lower-heading-source.docx");
    pkg.save(source.toFile());
    return source;
  }

  private static String run(String text, String font, int size) {
    return "<w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:eastAsia=\"" + font
        + "\"/><w:sz w:val=\"" + size + "\"/></w:rPr><w:t xml:space=\"preserve\">"
        + text + "</w:t></w:r>";
  }

  private static String text(ParagraphModel paragraph) {
    return paragraph.runs().stream().map(run -> run.text()).reduce("", String::concat);
  }
}
