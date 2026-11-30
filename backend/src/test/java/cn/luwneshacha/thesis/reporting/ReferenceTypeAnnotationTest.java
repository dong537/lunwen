package cn.luwneshacha.thesis.reporting;

import static org.junit.jupiter.api.Assertions.*;

import cn.luwneshacha.thesis.document.*;
import cn.luwneshacha.thesis.report.RuleDescriptions;
import cn.luwneshacha.thesis.report.RuleSummaryDescriptions;
import cn.luwneshacha.thesis.rules.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

class ReferenceTypeAnnotationTest {
  private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  @TempDir Path temp;

  @Test
  void schoolExamplesAndTheirTypeSpecificFieldsPassThroughThePublicDocumentChain() throws Exception {
    List<String> references = List.of(
        "[1] 刘国钧，陈绍业，王凤翥.图书馆目录［M］.北京：高等教育出版社，1957：15-18.",
        "[2] 张磊.基于Internet的远程控制计算机网络实验系统[D].大连：大连海事大学，2012：113.",
        "[3] 作者甲.论文集[C].上海：示例出版社，2024：1-5.",
        "[4] 作者乙.研究报告[R].北京：示例研究院，2024：7-9+12.",
        "[5] 陈东晓.浅议建构主义对东亚安全前景的再认识[J].国际观察.2000，(4):12-13.",
        "[6] 谢希德.创造学习的思路［Ｎ］.人民日报，2012-12-25(10).",
        "[7] 张美金.基于ASP技术的远程教育系统体系结构的研究[EB/OL].[2003-05-01].http://example.edu/index.htm .",
        "[8] 作者丙.网络专著[M/OL].[2024-02-29].https://example.edu/book.",
        "[9] 作者丁.网络首发[J/OL].示例期刊，2024：1-10.[2024-02-29].https://example.edu/article.");
    Path input = fixture(references.stream().map(ReferenceTypeAnnotationTest::paragraph).reduce("", String::concat), false);
    byte[] original = Files.readAllBytes(input);
    var parsed = parse(input);

    assertEquals(List.of("M", "D", "C", "R", "J", "N", "EB/OL", "M/OL", "J/OL"),
        parsed.references().stream().map(ReferenceEntryModel::category).toList());
    assertTrue(fieldFindings(parsed).isEmpty(), fieldFindings(parsed).toString());
    assertArrayEquals(original, Files.readAllBytes(input));
  }

  @Test
  void eachInvalidTypeGetsAConcreteCommentWithoutBorrowingAnotherTypesFields() throws Exception {
    List<String> references = List.of(
        "[1] 作者甲.专著[M].示例出版社，2024：1-5.",
        "[2] 作者乙.学位论文[D].大连：示例大学，2024.",
        "[3] 作者丙.期刊论文[J].示例期刊，2024：1-5.",
        "[4] 作者丁.新闻[N].示例日报，2024：10.",
        "[5] 作者戊.网络资料[EB/OL].[2023-02-29].",
        "[6] 作者己.新闻［Ｎ］.示例日报，2023-02-29(08).");
    Path input = fixture(references.stream().map(ReferenceTypeAnnotationTest::paragraph).reduce("", String::concat), false);
    byte[] original = Files.readAllBytes(input);
    var raw = new DocxReader().read(input);
    var findings = fieldFindings(new Docx4jDocumentParser().parse(raw));

    assertEquals(6, findings.size(), findings.toString());
    List<List<String>> required = List.of(List.of("出版地"), List.of("页码"), List.of("期号"),
        List.of("出版日期", "版次"), List.of("有效访问日期", "2023-02-29", "网络地址"),
        List.of("有效出版日期", "2023-02-29"));
    Path output = temp.resolve("type-errors.docx");
    var report = new CommentWriter().writeCopy(input, output, raw.sourceSha256(),
        AnnotationFindings.select(findings).representatives());
    assertTrue(report.outputWritten());
    assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN));
    var threads = CommentWriter.readThreads(output);
    assertEquals(6, threads.size());
    for (int index = 0; index < references.size(); index++) {
      String reference = references.get(index);
      var comment = threads.stream().filter(thread -> {
        try { return reference.equals(rangeText(output, thread.commentId())); }
        catch (Exception error) { throw new IllegalStateException(error); }
      }).findFirst().orElseThrow();
      assertTrue(comment.text().contains("[" + (index + 1) + "]"), comment.text());
      for (String field : required.get(index)) assertTrue(comment.text().contains(field), comment.text());
    }
    assertArrayEquals(original, Files.readAllBytes(input));
    assertEquals(paragraphTexts(parse(input)), paragraphTexts(parse(output)));
  }

  @Test
  void mixedTypesInOneParagraphKeepOriginalUtf16RangeFormattingAndUserCommentOnReinspection() throws Exception {
    String a = "[1] 作者甲.合成𠀀专著[M].示例出版社，2024：1-5.";
    String b = "[2] 作者乙.新闻［Ｎ］.示例日报，2024：10.";
    String content = "<w:p><w:commentRangeStart w:id=\"40\"/>"
        + run("  " + a).replace("</w:rPr>", "<w:highlight w:val=\"green\"/></w:rPr>")
        + "<w:r><w:br/></w:r><w:bookmarkStart w:id=\"7\" w:name=\"mixedTypes\"/>"
        + run("  [2] 作者乙.") + "<w:bookmarkEnd w:id=\"7\"/>" + run("新闻［Ｎ］.示例日报，2024：10.  ")
        + "<w:commentRangeEnd w:id=\"40\"/><w:r><w:commentReference w:id=\"40\"/></w:r></w:p>";
    Path originalPath = fixture(content, true);
    byte[] originalBytes = Files.readAllBytes(originalPath);
    String originalText = "  " + a + "\n  " + b + "  ";
    Path input = originalPath;
    for (int round = 0; round < 2; round++) {
      var raw = new DocxReader().read(input);
      var parsed = new Docx4jDocumentParser().parse(raw);
      assertEquals(List.of("M", "N"), parsed.references().stream().map(ReferenceEntryModel::category).toList());
      assertEquals(2, parsed.references().getFirst().source().start());
      assertEquals(2 + a.length() + 3, parsed.references().get(1).source().start());
      var findings = fieldFindings(parsed);
      assertEquals(2, findings.size());
      Path output = temp.resolve("mixed-types-" + round + ".docx");
      var report = new CommentWriter().writeCopy(input, output, raw.sourceSha256(),
          AnnotationFindings.select(findings).representatives());
      assertTrue(report.outputWritten());
      assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN));
      var threads = CommentWriter.readThreads(output);
      assertEquals(2, threads.size(), "系统批注应刷新，用户批注应保留");
      var systemComment = threads.stream().filter(thread -> !thread.text().contains("用户原批注")).findFirst().orElseThrow();
      assertTrue(systemComment.text().contains("[1]") && systemComment.text().contains("出版地"), systemComment.text());
      assertTrue(systemComment.text().contains("[2]") && systemComment.text().contains("出版日期")
          && systemComment.text().contains("版次"), systemComment.text());
      assertEquals(a + "\n  " + b, rangeText(output, systemComment.commentId()));
      var userComment = threads.stream().filter(thread -> thread.text().contains("用户原批注")).findFirst().orElseThrow();
      assertEquals(originalText, rangeText(output, userComment.commentId()));
      assertEquals(originalText, paragraphTexts(parse(output)).get(1));
      assertTrue(partText(output, "word/document.xml").contains("w:val=\"green\""));
      assertTrue(partText(output, "word/document.xml").contains("w:name=\"mixedTypes\""));
      input = output;
    }
    assertArrayEquals(originalBytes, Files.readAllBytes(originalPath));
  }

  @Test
  void reportReasonAndAdviceNameTheActualMissingFieldsOfThatEntry() throws Exception {
    var parsed = parse(fixture(paragraph("[1] 作者甲.新闻[N].示例日报，2024：10."), false));
    var finding = fieldFindings(parsed).getFirst();
    String reason = RuleDescriptions.reason(finding);
    String suggestion = RuleDescriptions.suggestion(finding);

    assertAll(
        () -> assertTrue(reason.contains("出版日期") && reason.contains("版次"), reason),
        () -> assertTrue(suggestion.contains("出版日期") && suggestion.contains("版次"), suggestion),
        () -> assertFalse(suggestion.contains("统一标点格式"), suggestion),
        () -> assertFalse(reason.contains("作者甲"), reason));
  }

  @Test
  void summaryRequirementIncludesNewspaperAndElectronicFields() {
    String requirement = RuleSummaryDescriptions.requirement("REF-04");

    assertAll(
        () -> assertTrue(requirement.contains("报纸") && requirement.contains("版次"), requirement),
        () -> assertTrue(requirement.contains("电子") && requirement.contains("访问日期")
            && requirement.contains("网络地址"), requirement),
        () -> assertTrue(requirement.contains("专著") && requirement.contains("期刊"), requirement));
  }

  private static List<CheckResult> fieldFindings(ParsedDocument document) {
    return new RuleEngine().check(document, RuleSet.schoolV1()).stream()
        .filter(result -> result.ruleId().equals("REF-04") && result.reasonCode().equals("REFERENCE_FIELDS_MISSING")).toList();
  }

  private static ParsedDocument parse(Path path) { return new Docx4jDocumentParser().parse(new DocxReader().read(path)); }
  private static List<String> paragraphTexts(ParsedDocument document) {
    return document.paragraphs().stream().map(p -> p.runs().stream().map(RunModel::text).reduce("", String::concat)).toList();
  }
  private static String paragraph(String text) { return "<w:p>" + run(text) + "</w:p>"; }
  private static String run(String text) {
    String escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    return "<w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"宋体\"/>"
        + "<w:sz w:val=\"24\"/></w:rPr><w:t xml:space=\"preserve\">" + escaped + "</w:t></w:r>";
  }

  private Path fixture(String content, boolean existingComment) throws Exception {
    Path file = Files.createTempFile(temp, "reference-types-", ".docx");
    var parts = new LinkedHashMap<>(Map.of(
        "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
            + (existingComment ? "<Override PartName=\"/word/comments.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml\"/>" : "") + "</Types>",
        "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
        "word/document.xml", "<w:document xmlns:w=\"" + W + "\"><w:body>" + paragraph("参考文献")
            + content + paragraph("致谢") + "<w:sectPr/></w:body></w:document>"));
    if (existingComment) {
      parts.put("word/comments.xml", "<w:comments xmlns:w=\"" + W + "\"><w:comment w:id=\"40\" w:author=\"原用户\">"
          + "<w:p><w:r><w:t>用户原批注</w:t></w:r></w:p></w:comment></w:comments>");
      parts.put("word/_rels/document.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
          + "<Relationship Id=\"rIdComments\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments\" Target=\"comments.xml\"/></Relationships>");
    }
    try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
      for (var entry : parts.entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
      }
    }
    return file;
  }

  private static String partText(Path path, String part) throws Exception {
    try (var zip = new java.util.zip.ZipFile(path.toFile())) {
      return new String(zip.getInputStream(zip.getEntry(part)).readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static String rangeText(Path path, String id) throws Exception {
    try (var zip = new java.util.zip.ZipFile(path.toFile())) {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      var document = factory.newDocumentBuilder().parse(zip.getInputStream(zip.getEntry("word/document.xml")));
      var result = new StringBuilder();
      collectRange(document.getDocumentElement(), id, new boolean[]{false}, result);
      return result.toString();
    }
  }

  private static void collectRange(Element element, String id, boolean[] active, StringBuilder result) {
    String name = element.getLocalName();
    if (name.equals("pPr") || name.equals("rPr")) return;
    if (name.equals("commentRangeStart") && id.equals(element.getAttributeNS(W, "id"))) active[0] = true;
    if (name.equals("commentRangeEnd") && id.equals(element.getAttributeNS(W, "id"))) active[0] = false;
    if (active[0] && name.equals("t")) result.append(element.getTextContent());
    if (active[0] && (name.equals("br") || name.equals("cr"))) result.append('\n');
    if (active[0] && name.equals("tab")) result.append('\t');
    for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling())
      if (node instanceof Element child) collectRange(child, id, active, result);
  }
}
