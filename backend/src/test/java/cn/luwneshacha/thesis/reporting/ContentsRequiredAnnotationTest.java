package cn.luwneshacha.thesis.reporting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.Docx4jDocumentParser;
import cn.luwneshacha.thesis.document.DocxReader;
import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.report.RuleDescriptions;
import cn.luwneshacha.thesis.rules.CheckResult;
import cn.luwneshacha.thesis.rules.Judgement;
import cn.luwneshacha.thesis.rules.RuleEngine;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;
import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.docx4j.wml.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContentsRequiredAnnotationTest {
  @TempDir Path directory;

  @Test
  void missingReferencesAndAcknowledgementEntriesDoNotRequireAnAbsentAppendix() throws Exception {
    Path source = fixture(List.of("第一章  绪论……1"), false);
    Annotation annotation = annotate(source, Set.of("TOC_REQUIRED_REFERENCES_MISSING",
        "TOC_REQUIRED_ACKNOWLEDGEMENT_MISSING"));

    assertTrue(annotation.comments().contains("参考文献"), annotation.comments());
    assertTrue(annotation.comments().contains("致谢"), annotation.comments());
    assertFalse(annotation.comments().contains("附录"), annotation.comments());
    assertTrue(annotation.findings().stream().noneMatch(finding ->
        finding.reasonCode().equals("TOC_REQUIRED_APPENDIX_MISSING")), annotation.findings().toString());
  }

  @Test
  void anExistingAppendixMissingFromContentsStillGetsAnAppendixSuggestion() throws Exception {
    Path source = fixture(List.of("第一章  绪论……1", "参考文献……2", "致    谢……3"), true);
    Annotation annotation = annotate(source, Set.of("TOC_REQUIRED_APPENDIX_MISSING"));

    assertTrue(annotation.comments().contains("论文已有附录"), annotation.comments());
    assertTrue(annotation.comments().contains("附录标题"), annotation.comments());
    assertTrue(annotation.comments().contains("页码"), annotation.comments());
    assertFalse(annotation.comments().contains("正文各章、参考文献"), annotation.comments());
  }

  @Test
  void anExistingEntryWithoutAPageGetsAPageSuggestionWithoutAddingSections() throws Exception {
    Path source = fixture(List.of("第一章  绪论……1", "参考文献", "致    谢……3"), false);
    Annotation annotation = annotate(source, Set.of("TOC_REQUIRED_ENTRY_PAGE_MISSING"));

    assertEquals("参考文献及对应数字页码", annotation.findings().getFirst().expected());
    assertTrue(annotation.comments().contains("该目录条目末尾"), annotation.comments());
    assertTrue(annotation.comments().contains("阿拉伯数字页码"), annotation.comments());
    assertFalse(annotation.comments().contains("补齐正文各章"), annotation.comments());
    assertFalse(annotation.comments().contains("附录"), annotation.comments());
  }

  private Annotation annotate(Path source, Set<String> expectedReasons) throws Exception {
    var raw = new DocxReader().read(source);
    var parsed = new Docx4jDocumentParser().parse(raw);
    var results = new RuleEngine().check(parsed, RuleSet.schoolV1());
    var findings = AnnotationFindings.select(results).representatives().stream()
        .filter(result -> result.ruleId().equals("TOC-REQUIRED-ENTRY")).toList();

    assertEquals(expectedReasons, findings.stream().map(CheckResult::reasonCode)
        .collect(Collectors.toSet()), results.toString());
    assertEquals(expectedReasons.size(), findings.size(), findings.toString());
    var contentsTitle = parsed.paragraphs().stream()
        .filter(paragraph -> text(paragraph).equals("目    录")).findFirst().orElseThrow();
    assertTrue(findings.stream().allMatch(finding -> finding.judgement() == Judgement.FAIL
        && finding.source().elementPath().equals(contentsTitle.source().elementPath())), findings.toString());

    Path target = directory.resolve("contents-required-annotated.docx");
    var report = new CommentWriter().writeCopy(source, target, raw.sourceSha256(), findings);
    assertTrue(report.outputWritten(), report.toString());
    assertEquals(findings.size(), report.items().size(), report.toString());
    assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN),
        report.toString());
    String comments;
    try (var zip = new ZipFile(target.toFile())) {
      comments = new String(zip.getInputStream(zip.getEntry("word/comments.xml"))
          .readAllBytes(), StandardCharsets.UTF_8);
    }
    for (CheckResult finding : findings)
      assertTrue(comments.contains(RuleDescriptions.suggestion(finding)), comments);
    var reread = new Docx4jDocumentParser().parse(new DocxReader().read(target));
    assertEquals(parsed.paragraphs().stream().map(ContentsRequiredAnnotationTest::text).toList(),
        reread.paragraphs().stream().map(ContentsRequiredAnnotationTest::text).toList());
    return new Annotation(findings, comments);
  }

  private Path fixture(List<String> contentsEntries, boolean appendix) throws Exception {
    var pkg = WordprocessingMLPackage.createPackage();
    String toc = paragraph("目    录") + "<w:p/>" + contentsEntries.stream()
        .map(entry -> "<w:p><w:pPr><w:pStyle w:val=\"TOC1\"/></w:pPr>"
            + run(entry, "宋体", 24) + "</w:p>")
        .collect(Collectors.joining());
    String body = heading("第一章  绪论") + "<w:p/>" + paragraph("本文说明测试方法。")
        + heading("参考文献") + "<w:p/>" + paragraph("[1] 作者.题名[M].北京：出版社，2026：1-2.")
        + heading("致    谢") + "<w:p/>" + paragraph("感谢指导教师。")
        + (appendix ? heading("附    录") + "<w:p/>" + heading("附录A 测试记录")
            + paragraph("测试记录内容。") : "");
    pkg.getMainDocumentPart().setContents((Document) XmlUtils.unmarshalString(
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:body>" + toc + body + "</w:body></w:document>"));
    Path source = directory.resolve("contents-required-source.docx");
    pkg.save(source.toFile());
    return source;
  }

  private static String paragraph(String text) {
    return "<w:p>" + run(text, "宋体", 24) + "</w:p>";
  }

  private static String heading(String text) {
    return "<w:p><w:pPr><w:outlineLvl w:val=\"0\"/><w:jc w:val=\"center\"/></w:pPr>"
        + run(text, "黑体", 32) + "</w:p>";
  }

  private static String run(String text, String font, int size) {
    return "<w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:eastAsia=\"" + font
        + "\"/><w:sz w:val=\"" + size + "\"/></w:rPr><w:t xml:space=\"preserve\">"
        + text + "</w:t></w:r>";
  }

  private static String text(ParagraphModel paragraph) {
    return paragraph.runs().stream().map(run -> run.text()).reduce("", String::concat);
  }

  private record Annotation(List<CheckResult> findings, String comments) { }
}
