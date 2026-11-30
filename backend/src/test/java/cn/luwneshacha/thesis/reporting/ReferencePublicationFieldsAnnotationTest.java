package cn.luwneshacha.thesis.reporting;

import static org.junit.jupiter.api.Assertions.*;

import cn.luwneshacha.thesis.document.*;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

class ReferencePublicationFieldsAnnotationTest {
  private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  @TempDir Path temp;

  @ParameterizedTest
  @ValueSource(strings = {"<w:br/>", "<w:cr/>"})
  void splitsExplicitNewNumbersAcrossRunsAndBookmarksAtOriginalUtf16Offsets(String control) throws Exception {
    String first = "[1] 作者甲. 合成𠀀题名[D]. 示例大学,2025.";
    String second = "［2］ 作者乙. 另一题名[D]. 示例研究院,2023.";
    Path input = fixture("<w:p>" + run("  " + first) + "<w:r>" + control + "</w:r>"
        + "<w:bookmarkStart w:id=\"7\" w:name=\"ref\"/>" + run("  ［2］ 作者乙. ")
        + "<w:bookmarkEnd w:id=\"7\"/>" + run("另一题名[D]. 示例研究院,2023.  ") + "</w:p>");
    var parsed = parse(input);
    assertEquals(2, parsed.references().size());
    var a = parsed.references().get(0);
    var b = parsed.references().get(1);
    assertEquals(List.of("1", "2"), parsed.references().stream().map(ReferenceEntryModel::number).toList());
    assertEquals(List.of("D", "D"), parsed.references().stream().map(ReferenceEntryModel::category).toList());
    assertEquals(first, a.text());
    assertEquals(second, b.text());
    assertEquals(2, a.source().start());
    assertEquals(2 + first.length(), a.source().end());
    assertEquals(a.source().end() + 3, b.source().start());
    assertEquals(b.source().start() + second.length(), b.source().end());
    assertEquals(a.source().elementPath(), b.source().elementPath());
    assertEquals(2, missingFields(parsed).size());
    for (var finding : missingFields(parsed)) {
      assertTrue(finding.actual().contains("页码"));
      assertTrue(finding.actual().contains("出版地：出版者或授予单位的著录结构"));
    }
  }

  @Test
  void doesNotBorrowTheNextEntriesCategoryAuthorYearOrPages() throws Exception {
    String first = "[1] 作者甲. 合成题名[D]. 示例市:示例大学,2025.";
    String second = "[2] 作者乙. 另一题名. 另一市:出版社,2024:1-5.";
    var parsed = parse(fixture("<w:p>" + run(first) + "<w:r><w:br/></w:r>" + run(second) + "</w:p>"));
    assertEquals(2, parsed.references().size());
    var a = parsed.references().get(0);
    var b = parsed.references().get(1);
    assertEquals("作者甲", a.authorText());
    assertEquals("2025", a.yearText());
    assertNull(a.pagesText());
    assertNull(b.category());
    assertNull(b.authorText());
    assertNull(b.yearText());
    var results = new RuleEngine().check(parsed, RuleSet.schoolV1());
    assertTrue(results.stream().anyMatch(r -> r.ruleId().equals("REF-04") && r.actual().contains("页码") && r.source().equals(a.source())));
    assertTrue(results.stream().anyMatch(r -> r.ruleId().equals("REF-02") && r.source().equals(b.source())));
  }

  @ParameterizedTest
  @ValueSource(strings = {"M", "C", "D", "R"})
  void aPublicationYearOrInstitutionNumberIsNotAPage(String category) throws Exception {
    var parsed = parse(fixture("<w:p>" + run("[1] 作者甲. 合成题名[" + category + "]. 示例市:研究院:2025.") + "</w:p>"
        + "<w:p>" + run("[2] 作者乙. 另一题名[" + category + "]. 示例市:2020研究院,2024.") + "</w:p>"
        + "<w:p>" + run("[3] 作者丙. 第三题名[" + category + "]. 示例市:University2020Press,2023:12-15+19.") + "</w:p>"));
    assertEquals(3, parsed.references().size());
    assertEquals(List.of("2025", "2024", "2023"), parsed.references().stream().map(ReferenceEntryModel::yearText).toList());
    assertNull(parsed.references().get(0).pagesText());
    assertNull(parsed.references().get(1).pagesText());
    assertEquals("12-15+19", parsed.references().get(2).pagesText());
    assertEquals("示例市:University2020Press", parsed.references().get(2).sourceText());
    assertEquals(2, missingFields(parsed).size());
    assertTrue(missingFields(parsed).stream().allMatch(r -> r.actual().endsWith("；缺少页码")));
  }

  @ParameterizedTest
  @CsvSource({"M,false", "C,false", "D,false", "R,false", "M,true", "C,true", "D,true", "R,true"})
  void preservesPaperPublicationFieldsAndReportsOnlyTheActualMissingFields(String category, boolean fullWidth) throws Exception {
    String colon = fullWidth ? "：" : ":";
    String comma = fullWidth ? "，" : ",";
    String marker = fullWidth ? "［" + category + "］．" : "[" + category + "].";
    String placeAndSource = "示例市" + colon + "示例出版社";
    String prefix = "作者甲. 合成题名" + marker + " ";
    var parsed = parse(fixture("<w:p>" + run("[1] " + prefix + placeAndSource + comma + "2025" + colon + "1-5+9.") + "</w:p>"
        + "<w:p>" + run("[2] " + prefix + "示例出版社" + comma + "2025" + colon + "1-5+9.") + "</w:p>"
        + "<w:p>" + run("[3] " + prefix + placeAndSource + comma + "2025.") + "</w:p>"));
    assertEquals(3, parsed.references().size());
    assertEquals("1-5+9", parsed.references().get(0).pagesText());
    var missing = missingFields(parsed);
    assertEquals(2, missing.size());
    assertTrue(missing.get(0).actual().endsWith("；缺少出版地：出版者或授予单位的著录结构"));
    assertTrue(missing.get(1).actual().endsWith("；缺少页码"));
  }

  @Test
  void keepsAnOrdinaryInternalLineBreakAndTitleBracketsInOneEntry() throws Exception {
    var parsed = parse(fixture("<w:p>" + run("[1] 作者甲. 名称含[12]的合成题名[D].")
        + "<w:r><w:br/></w:r>" + run("示例市:示例大学,2025:1-5.") + "</w:p>"));
    assertEquals(1, parsed.references().size());
    assertEquals("D", parsed.references().getFirst().category());
    assertEquals("1-5", parsed.references().getFirst().pagesText());
    assertTrue(missingFields(parsed).isEmpty());
  }

  @ParameterizedTest
  @ValueSource(strings = {" ", ".", "。", "．"})
  void retainsAnExistingPublicationYearDespiteItsSeparator(String separator) throws Exception {
    var parsed = parse(fixture("<w:p>" + run("[1] 作者甲. 合成题名[D]. 示例市:示例大学" + separator
        + "2025:1-5.") + "</w:p>"));
    assertEquals("2025", parsed.references().getFirst().yearText());
    assertEquals("1-5", parsed.references().getFirst().pagesText());
    assertTrue(missingFields(parsed).isEmpty());
  }

  @Test
  void retainsCommaRangePagesAfterThePaperPublicationYear() throws Exception {
    var parsed = parse(fixture("<w:p>" + run("[1] 作者甲. 合成题名[M]. 示例市:示例出版社,2025,1-5+9.") + "</w:p>"));
    assertEquals("2025", parsed.references().getFirst().yearText());
    assertEquals("1-5+9", parsed.references().getFirst().pagesText());
    assertTrue(missingFields(parsed).isEmpty());
  }

  @Test
  void preservesOnlineJournalCommaPagesNewspaperEditionAndOnlineBookRules() throws Exception {
    var parsed = parse(fixture("<w:p>" + run("[1] 作者甲. 网络期刊[J/OL]. 示例期刊, 1-10[2025-01-01]. https://example.org/a") + "</w:p>"
        + "<w:p>" + run("[2] 作者乙. 报纸文章[N]. 示例日报,2025-01-02(03).") + "</w:p>"
        + "<w:p>" + run("[3] 作者丙. 网络专著[M/OL]. https://example.org/b[2025-01-01].") + "</w:p>"));
    assertEquals(List.of("J/OL", "N", "M/OL"), parsed.references().stream().map(ReferenceEntryModel::category).toList());
    assertEquals("1-10", parsed.references().get(0).pagesText());
    assertEquals("03", parsed.references().get(1).pagesText());
    assertEquals("https://example.org/b", parsed.references().get(2).sourceText());
    assertTrue(missingFields(parsed).stream().noneMatch(r -> r.source().equals(parsed.references().get(2).source())));
  }

  @Test
  void splitEntriesCheckEachPhysicalRunAndParagraphOnlyOnce() throws Exception {
    String a = "[1] 作者甲. 合成题名[D]. 示例市:示例大学,2025:1-5.";
    String b = "[2] 作者乙. 另一题名[D]. 示例市:示例研究院,2023:1-5.";
    String good = run(a).replace("</w:t></w:r>", "</w:t><w:br/><w:t xml:space=\"preserve\">[2] </w:t></w:r>");
    String bad = run(b.substring(4)).replace("宋体", "黑体").replace("w:val=\"24\"", "w:val=\"28\"");
    var parsed = parse(fixture("<w:p><w:pPr><w:spacing w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>"
        + good + bad + "</w:p>"));
    assertEquals(2, parsed.references().size());
    var evaluation = new RuleEngine().checkWithExecution(parsed, RuleSet.schoolV1());
    var second = parsed.references().get(1);
    for (String rule : List.of("REF-FONT", "REF-SIZE")) {
      var failures = evaluation.results().stream().filter(r -> r.ruleId().equals(rule)
          && r.judgement() == Judgement.FAIL).toList();
      assertEquals(1, failures.size(), rule);
      assertEquals(second.source().start() + 4, failures.getFirst().source().start(), rule);
      assertEquals(second.source().end(), failures.getFirst().source().end(), rule);
      var run = evaluation.ruleRuns().stream().filter(r -> r.ruleId().equals(rule)).findFirst().orElseThrow();
      assertEquals(2, run.candidateCount(), rule);
      assertEquals(2, run.checkedCount(), rule);
    }
    var line = evaluation.ruleRuns().stream().filter(r -> r.ruleId().equals("REF-LINE")).findFirst().orElseThrow();
    assertEquals(1, line.candidateCount());
    assertEquals(1, evaluation.results().stream().filter(r -> r.ruleId().equals("REF-LINE")
        && r.judgement() == Judgement.FAIL).count());
  }

  @Test
  void formalCommentReadbackCoversBothEntriesAndNamesTheirActualMissingFields() throws Exception {
    String a = "[1] 作者甲. 合成题名[D]. 示例大学,2025.";
    String b = "[2] 作者乙. 另一题名[D]. 示例研究院,2023.";
    Path input = fixture("<w:p>" + run(a) + "<w:r><w:br/></w:r>" + run(b) + "</w:p>");
    var raw = new DocxReader().read(input);
    var parsed = new Docx4jDocumentParser().parse(raw);
    var selected = AnnotationFindings.select(missingFields(parsed)).representatives();
    assertEquals(2, selected.size());
    Path output = temp.resolve("marked.docx");
    var report = new CommentWriter().writeCopy(input, output, raw.sourceSha256(), selected);
    assertTrue(report.outputWritten());
    assertTrue(report.items().stream().allMatch(r -> r.status() == AnnotationStatus.WRITTEN));
    var threads = CommentWriter.readThreads(output);
    assertEquals(1, threads.size(), "仍按原有同段一条批注策略");
    String advice = threads.getFirst().text();
    assertAll(
        () -> assertTrue(advice.contains("[1]") && advice.contains("[2]"), advice),
        () -> assertTrue(advice.contains("页码") && advice.contains("出版地"), advice),
        () -> assertEquals(a + "\n" + b, rangeText(output, threads.getFirst().commentId())));
    assertEquals(text(parsed.paragraphs().get(1)), text(parse(output).paragraphs().get(1)));
    assertEquals(raw.sourceSha256(), new DocxReader().read(input).sourceSha256());
  }

  @Test
  void retainsTheWholeReferenceRangeOnRepeatWithExistingCommentsAndMixedControls() throws Exception {
    String title = "合成题名".repeat(24);
    String a = "[1] 作者甲. " + title + "[D]. 示例大学,2025.";
    String b = "[2] 作者乙. " + title + "[D]. 示例研究院,2023.";
    String content = run("  " + a).replace("</w:rPr>", "<w:highlight w:val=\"green\"/></w:rPr>")
        .replace("</w:t></w:r>", "</w:t><w:br/><w:cr/><w:tab/><w:t xml:space=\"preserve\">  "
            + b + "  </w:t></w:r>");
    Path original = fixture("<w:p><w:commentRangeStart w:id=\"40\"/>" + content
        + "<w:commentRangeEnd w:id=\"40\"/><w:r><w:commentReference w:id=\"40\"/></w:r></w:p>", true);
    String originalText = text(parse(original).paragraphs().get(1));
    Path input = original;
    for (int round = 0; round < 2; round++) {
      var raw = new DocxReader().read(input);
      var selected = AnnotationFindings.select(missingFields(new Docx4jDocumentParser().parse(raw))).representatives();
      assertEquals(2, selected.size());
      Path output = temp.resolve("repeat-" + round + ".docx");
      var report = new CommentWriter().writeCopy(input, output, raw.sourceSha256(), selected);
      assertTrue(report.outputWritten());
      assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN));
      var threads = CommentWriter.readThreads(output);
      assertEquals(2, threads.size(), "重复审核应刷新系统批注，保留用户批注");
      assertEquals(1, threads.stream().filter(t -> t.text().contains("用户原批注")).count());
      assertEquals(1, threads.stream().filter(t -> t.text().contains("[1]") && t.text().contains("[2]")).count());
      for (var thread : threads) {
        assertEquals(thread.text().contains("用户原批注") ? originalText : a + "\n\n\t  " + b,
            rangeText(output, thread.commentId()));
      }
      assertEquals(originalText, text(parse(output).paragraphs().get(1)));
      assertTrue(partText(output, "word/document.xml").contains("w:val=\"green\""));
      input = output;
    }
  }

  @Test
  void explicitlyRejectsUnknownMixedRunContentInsteadOfReportingAZeroWidthSuccess() throws Exception {
    String title = "合成题名".repeat(24);
    String content = run("  [1] 作者甲. " + title + "[D]. 示例大学,2025.")
        .replace("</w:t></w:r>", "</w:t><w:instrText> UNKNOWN </w:instrText><w:br/>"
            + "<w:t>[2] 作者乙. " + title + "[D]. 示例研究院,2023.  </w:t></w:r>");
    Path input = fixture("<w:p>" + content + "</w:p>");
    var raw = new DocxReader().read(input);
    var findings = AnnotationFindings.select(missingFields(new Docx4jDocumentParser().parse(raw))).representatives();
    assertEquals(2, findings.size());
    var report = new CommentWriter().writeCopy(input, temp.resolve("unsupported.docx"), raw.sourceSha256(), findings);
    assertFalse(report.outputWritten());
    assertEquals(2, report.items().size());
    assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.UNSUPPORTED_ANCHOR
        && item.reason().startsWith("PRECISE_RANGE_COMPLEX")));
  }

  @Test
  void preservesComplexRunContentWhenTheRangeDoesNotNeedToSplitIt() throws Exception {
    String title = "合成题名".repeat(24);
    String a = "[1] 作者甲. " + title + "[D]. 示例大学,2025.";
    String b = "[2] 作者乙. " + title + "[D]. 示例研究院,2023.";
    String content = run(a).replace("</w:t></w:r>", "</w:t><w:instrText> UNKNOWN </w:instrText><w:br/>"
        + "<w:t>" + b + "</w:t></w:r>");
    Path input = fixture("<w:p>" + content + "</w:p>");
    var raw = new DocxReader().read(input);
    var findings = AnnotationFindings.select(missingFields(new Docx4jDocumentParser().parse(raw))).representatives();
    assertEquals(2, findings.size());
    Path output = temp.resolve("preserved-complex.docx");
    var report = new CommentWriter().writeCopy(input, output, raw.sourceSha256(), findings);
    assertTrue(report.outputWritten());
    assertTrue(report.items().stream().allMatch(item -> item.status() == AnnotationStatus.WRITTEN));
    var threads = CommentWriter.readThreads(output);
    assertEquals(1, threads.size());
    assertEquals(a + "\n" + b, rangeText(output, threads.getFirst().commentId()));
    assertEquals(a + "\n" + b, text(parse(output).paragraphs().get(1)));
    assertTrue(partText(output, "word/document.xml").contains(" UNKNOWN "));
  }

  private static List<CheckResult> missingFields(ParsedDocument document) {
    return new RuleEngine().check(document, RuleSet.schoolV1()).stream().filter(r -> r.ruleId().equals("REF-04")
        && r.reasonCode().equals("REFERENCE_FIELDS_MISSING")).toList();
  }

  private static ParsedDocument parse(Path path) { return new Docx4jDocumentParser().parse(new DocxReader().read(path)); }
  private static String text(ParagraphModel p) { return p.runs().stream().map(RunModel::text).reduce("", String::concat); }
  private static String run(String text) {
    return "<w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"宋体\"/>"
        + "<w:sz w:val=\"24\"/></w:rPr><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
  }

  private Path fixture(String content) throws Exception { return fixture(content, false); }

  private Path fixture(String content, boolean existingComment) throws Exception {
    Path file = Files.createTempFile(temp, "references-", ".docx");
    var parts = new LinkedHashMap<>(Map.of(
        "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
            + (existingComment ? "<Override PartName=\"/word/comments.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml\"/>" : "") + "</Types>",
        "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
        "word/document.xml", "<w:document xmlns:w=\"" + W + "\"><w:body><w:p>" + run("参考文献") + "</w:p>"
            + content + "<w:p>" + run("致谢") + "</w:p><w:sectPr/></w:body></w:document>"));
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
      var factory = DocumentBuilderFactory.newInstance(); factory.setNamespaceAware(true);
      var doc = factory.newDocumentBuilder().parse(zip.getInputStream(zip.getEntry("word/document.xml")));
      var state = new boolean[]{false}; var result = new StringBuilder();
      collectRange(doc.getDocumentElement(), id, state, result);
      return result.toString();
    }
  }

  private static void collectRange(Element e, String id, boolean[] active, StringBuilder result) {
    if (e.getLocalName().equals("pPr") || e.getLocalName().equals("rPr")) return;
    if (e.getLocalName().equals("commentRangeStart") && id.equals(e.getAttributeNS(W, "id"))) active[0] = true;
    if (e.getLocalName().equals("commentRangeEnd") && id.equals(e.getAttributeNS(W, "id"))) active[0] = false;
    if (active[0] && e.getLocalName().equals("t")) result.append(e.getTextContent());
    if (active[0] && (e.getLocalName().equals("br") || e.getLocalName().equals("cr"))) result.append('\n');
    if (active[0] && e.getLocalName().equals("tab")) result.append('\t');
    for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element child) collectRange(child, id, active, result);
  }
}
