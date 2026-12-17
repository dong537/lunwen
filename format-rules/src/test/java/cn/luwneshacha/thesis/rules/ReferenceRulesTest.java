package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.ParagraphFormatting;
import cn.luwneshacha.thesis.document.ReferenceEntryModel;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import cn.luwneshacha.thesis.document.UnparsedReference;
import cn.luwneshacha.thesis.report.ReferenceRuleComments;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ReferenceRulesTest {
  private static final RuleSet RULES = RuleSet.schoolV1();

  @Test
  void bibliographyRulesReportTypeFieldsDuplicatesNumberSequenceAndOrdinarySpace() {
    String firstText = "[1]\u00a0Author. Missing category.";
    String duplicateText = "[1] Author. Title[J]. Journal, 2024.";
    SourceAddress firstSource = source(10, 10 + firstText.length());
    SourceAddress duplicateSource = source(20, 20 + duplicateText.length());
    ReferenceEntryModel first = new ReferenceEntryModel(firstSource, "1", firstText,
        null, false, "Author", "Missing category", null, null, null,
        null, null, null, null, false);
    ReferenceEntryModel duplicate = new ReferenceEntryModel(duplicateSource, "1", duplicateText,
        "J", false, "Author", "Title", "Journal", "2024", null,
        null, null, null, null, false);

    ReferenceAuditResult audit = ReferenceRules.audit(
        List.of(first, duplicate), List.of(), Map.of(), RULES);

    assertFinding(audit, "REF-02", Judgement.FAIL, firstSource);
    assertFinding(audit, "REF-03", Judgement.FAIL, duplicateSource);
    assertFinding(audit, "REF-04", Judgement.FAIL, duplicateSource);
    assertFinding(audit, "REF-05", Judgement.FAIL, firstSource);
    CheckResult spacing = audit.findings().stream()
        .filter(finding -> finding.ruleId().equals("REF-07")
            && "REFERENCE_NUMBER_SPACING_MISMATCH".equals(finding.reasonCode()))
        .findFirst().orElseThrow();
    assertEquals(Judgement.FAIL, spacing.judgement());
    assertEquals(source(13, 14), spacing.source(),
        "NBSP after [1] must be the only source range highlighted for separator failure");
  }

  @Test
  void delegatesAutomaticNumberSpacingToTheDocumentWidePolicy() {
    SourceAddress tabSource = source(120, 160);
    ReferenceEntryModel tabNumbered = new ReferenceEntryModel(tabSource, "1",
        "Author. Title[J]. Journal, 2024.", "J", false, "Author", "Title", "Journal",
        "2024", null, null, null, 0, 0, true, "tab", false);
    SourceAddress ordinarySpaceSource = source(170, 210);
    ReferenceEntryModel ordinarySpace = new ReferenceEntryModel(ordinarySpaceSource, "1",
        "Author. Title[J]. Journal, 2024.", "J", false, "Author", "Title", "Journal",
        "2024", null, null, null, 1, 0, true, "space", false);

    ReferenceAuditResult tabAudit = ReferenceRules.audit(List.of(tabNumbered), List.of(), Map.of(), RULES);
    ReferenceAuditResult spaceAudit = ReferenceRules.audit(List.of(ordinarySpace), List.of(), Map.of(), RULES);

    assertFalse(tabAudit.findings().stream()
        .anyMatch(finding -> finding.reasonCode() != null
            && finding.reasonCode().startsWith("REFERENCE_NUMBER_SPACING")));
    assertFalse(spaceAudit.findings().stream()
        .anyMatch(finding -> finding.reasonCode() != null
            && finding.reasonCode().startsWith("REFERENCE_NUMBER_SPACING")));
  }

  @Test
  void missingAutomaticSpacingEvidenceDoesNotCreateAReferenceSpacingReview() {
    SourceAddress source = source(220, 260);
    ReferenceEntryModel unknown = new ReferenceEntryModel(source, "1",
        "Author. Title[J]. Journal, 2024.", "J", false, "Author", "Title", "Journal",
        "2024", null, null, null, null, null, true, null, false);

    ReferenceAuditResult audit = ReferenceRules.audit(List.of(unknown), List.of(), Map.of(), RULES);

    assertFalse(audit.findings().stream()
        .anyMatch(finding -> finding.reasonCode() != null
            && finding.reasonCode().startsWith("REFERENCE_NUMBER_SPACING")));
    assertEquals(new RuleCoverage(1, 1, 0), audit.coverage().get("REF-07"));
  }

  @Test
  void incompleteCandidateMakesReferenceCountReviewInsteadOfFalseFailure() {
    SourceAddress source = source(30, 31);
    UnparsedReference unknown = new UnparsedReference("无法识别的文献候选", source,
        "REFERENCE_ENTRY_UNRECOGNIZED");

    ReferenceAuditResult audit = ReferenceRules.audit(
        List.of(), List.of(unknown), Map.of(), RULES, source(25, 30));

    CheckResult count = finding(audit, "REF-05");
    assertEquals(Judgement.REVIEW, count.judgement());
    assertEquals("REFERENCE_COUNT_EVIDENCE_INCOMPLETE", count.reasonCode());
    assertEquals(source, count.source());
    assertEquals(new RuleCoverage(1, 0, 1), audit.coverage().get("REF-05"));
    assertFalse(audit.findings().stream().anyMatch(finding ->
        finding.ruleId().equals("REF-05") && finding.judgement() == Judgement.FAIL));
  }

  @Test
  void partiallyParsedEntryKeepsTheCollectionCountUnderReview() {
    SourceAddress source = source(32, 40);
    ReferenceEntryModel uncertain = new ReferenceEntryModel(source, null,
        "作者.题名", null, true);

    ReferenceAuditResult audit = ReferenceRules.audit(
        List.of(uncertain), List.of(), Map.of(), RULES);

    CheckResult count = finding(audit, "REF-05");
    assertEquals(Judgement.REVIEW, count.judgement());
    assertEquals("REFERENCE_COUNT_EVIDENCE_INCOMPLETE", count.reasonCode());
    assertEquals(source, count.source());
    assertEquals(new RuleCoverage(1, 0, 1), audit.coverage().get("REF-05"));
    assertFalse(audit.findings().stream().anyMatch(result ->
        "REF-05".equals(result.ruleId()) && result.judgement() == Judgement.FAIL));
  }

  @Test
  void unparsedCandidateKeepsCountUnknownEvenWhenTenEntriesWereRecognized() {
    List<ReferenceEntryModel> entries = IntStream.rangeClosed(1, 10)
        .mapToObj(number -> validEntry(number, source(number * 100, number * 100 + 90)))
        .toList();
    UnparsedReference unknown = new UnparsedReference("尚未确认的文献候选", source(1100, 1110),
        "REFERENCE_ENTRY_UNRECOGNIZED");

    ReferenceAuditResult audit = ReferenceRules.audit(
        entries, List.of(unknown), Map.of(), RULES);

    assertEquals(Judgement.REVIEW, finding(audit, "REF-05").judgement());
    assertEquals(new RuleCoverage(1, 0, 1), audit.coverage().get("REF-05"));
    assertEquals(List.of(unknown), audit.unparsed());
  }

  @Test
  void tenCompleteEntriesSatisfyMinimumWithoutThesisBodyCitationFindings() {
    List<ReferenceEntryModel> entries = IntStream.rangeClosed(1, 10)
        .mapToObj(number -> validEntry(number, source(number * 100, number * 100 + 90)))
        .toList();

    ReferenceAuditResult audit = ReferenceRules.audit(entries, List.of(), Map.of(), RULES);

    assertEquals(new RuleCoverage(1, 1, 0), audit.coverage().get("REF-05"));
    assertFalse(audit.findings().stream().anyMatch(result -> "REF-05".equals(result.ruleId())),
        audit.findings().toString());
    assertFalse(audit.findings().stream().anyMatch(result -> "REF-03".equals(result.ruleId())),
        "A bibliography without thesis body evidence must not report uncited references");
  }

  @Test
  void explicitlyEmptyReferenceSectionFailsTheTenEntryMinimumAtItsHeading() {
    SourceAddress heading = source(40, 44);

    ReferenceAuditResult audit = ReferenceRules.audit(
        List.of(), List.of(), Map.of(), RULES, heading);

    CheckResult count = finding(audit, "REF-05");
    assertEquals(Judgement.FAIL, count.judgement());
    assertEquals("REFERENCE_COUNT_TOO_LOW", count.reasonCode());
    assertEquals(heading, count.source());
    assertEquals(new RuleCoverage(1, 1, 0), audit.coverage().get("REF-05"));
  }

  @Test
  void chineseAndAsciiParenthesesUseTheirOwnFontSlots() {
    String text = "[1] Author. Title[M]. Publisher, 2024.";
    SourceAddress paragraphSource = source(50, 50 + text.length());
    ReferenceEntryModel entry = new ReferenceEntryModel(paragraphSource, "1",
        text, "M", false,
        "Author", "Title", "Publisher: Press", "2024", "1-2",
        null, null, null, null, false);
    List<RunModel> correctRuns = List.of(
        run("（）", "Times New Roman", "Times New Roman", "宋体", paragraphSource),
        run("()", "Times New Roman", "Times New Roman", "宋体", paragraphSource));

    ReferenceAuditResult correct = auditWithRuns(entry, correctRuns, paragraphSource);

    assertFalse(correct.findings().stream().anyMatch(finding -> finding.ruleId().equals("REF-FONT")),
        "full-width Chinese punctuation uses East Asia/宋体 while ASCII parentheses use ascii/Times New Roman");

    RunModel wrongAscii = run("()", "宋体", "宋体", "宋体", paragraphSource);
    ReferenceAuditResult asciiFailure = auditWithRuns(entry,
        List.of(correctRuns.getFirst(), wrongAscii), paragraphSource);
    CheckResult ascii = asciiFailure.findings().stream()
        .filter(finding -> finding.ruleId().equals("REF-FONT"))
        .findFirst().orElseThrow();
    assertEquals(Judgement.FAIL, ascii.judgement());
    assertTrue(ascii.actual().contains("普通半角标点字体=宋体"), ascii.actual());

    RunModel wrongEastAsia = run("（）", "Times New Roman", "Times New Roman", "Arial", paragraphSource);
    ReferenceAuditResult eastAsiaFailure = auditWithRuns(entry,
        List.of(wrongEastAsia, correctRuns.getLast()), paragraphSource);
    CheckResult eastAsia = eastAsiaFailure.findings().stream()
        .filter(finding -> finding.ruleId().equals("REF-FONT"))
        .findFirst().orElseThrow();
    assertEquals(Judgement.FAIL, eastAsia.judgement());
    assertTrue(eastAsia.actual().contains("中文及全角标点字体=Arial"), eastAsia.actual());
  }

  @Test
  void absentFontEvidenceForPunctuationIsReview() {
    String text = "[1] Author. Title[M]. Publisher, 2024.";
    SourceAddress paragraphSource = source(60, 60 + text.length());
    ReferenceEntryModel entry = new ReferenceEntryModel(paragraphSource, "1",
        text, "M", false,
        "Author", "Title", "Publisher: Press", "2024", "1-2",
        null, null, null, null, false);
    RunModel unknownFonts = run("（）", null, null, null, paragraphSource);

    ReferenceAuditResult audit = auditWithRuns(entry, List.of(unknownFonts), paragraphSource);

    CheckResult font = audit.findings().stream()
        .filter(finding -> finding.ruleId().equals("REF-FONT"))
        .findFirst().orElseThrow();
    assertEquals(Judgement.REVIEW, font.judgement());
    assertEquals("FONT_UNKNOWN", font.reasonCode());
    assertNotNull(font.source());
  }

  @Test
  void wrongReferenceSizeAndLineSpacingFailWithoutCheckingBodyIndent() {
    SourceAddress paragraphSource = source(70, 100);
    ReferenceEntryModel entry = validEntry(1, paragraphSource);
    RunModel wrongSize = new RunModel("Title()", "Times New Roman", "Times New Roman", "宋体",
        null, 21, null, false, null, paragraphSource);
    Formatting paragraph = new Formatting(List.of(wrongSize), 0, 0, null, null, null,
        null, null, 240, "auto", paragraphSource, false, false, false, false);

    ReferenceAuditResult audit = ReferenceRules.audit(
        List.of(entry), List.of(), Map.of(paragraphSource, paragraph), RULES);

    CheckResult size = finding(audit, "REF-SIZE");
    assertEquals(Judgement.FAIL, size.judgement());
    assertEquals("SIZE_MISMATCH", size.reasonCode());
    CheckResult line = finding(audit, "REF-LINE");
    assertEquals(Judgement.FAIL, line.judgement());
    assertEquals("LINE_SPACING_MISMATCH", line.reasonCode());
    assertFalse(audit.findings().stream().anyMatch(result ->
        result.ruleId().contains("INDENT") || result.ruleId().startsWith("BODY")),
        "Reference paragraphs do not inherit the body first-line indent requirement");
  }

  @Test
  void unknownReferenceSizeAndLineSpacingRemainReview() {
    SourceAddress paragraphSource = source(80, 100);
    ReferenceEntryModel entry = validEntry(1, paragraphSource);
    RunModel unknownSize = new RunModel("Title()", "Times New Roman", "Times New Roman", "宋体",
        null, null, null, false, null, paragraphSource);
    Formatting paragraph = new Formatting(List.of(unknownSize), null, null, null, null,
        null, null, null, null, null, paragraphSource, false, false, false, false);

    ReferenceAuditResult audit = ReferenceRules.audit(
        List.of(entry), List.of(), Map.of(paragraphSource, paragraph), RULES);

    assertEquals(Judgement.REVIEW, finding(audit, "REF-SIZE").judgement());
    assertEquals(Judgement.REVIEW, finding(audit, "REF-LINE").judgement());
    assertEquals(new RuleCoverage(1, 0, 1), audit.coverage().get("REF-SIZE"));
    assertEquals(new RuleCoverage(1, 0, 1), audit.coverage().get("REF-LINE"));
  }

  @Test
  void preservesThesisWordCommentsWhenSharingReferenceCommentText() {
    Map<String, String> expectedSuggestions = Map.of(
        "REFERENCE_NOT_CITED", "这条参考文献未在正文中找到对应引用。",
        "CITED_REFERENCE_MISSING", "正文引用编号在文末参考文献中没有对应条目。",
        "CITATION_RANGE_MISMATCH", "检查正文中的引用范围，确保每个编号都有对应的文末参考文献。",
        "REFERENCE_ORDER_MISMATCH", "请按正文第一次出现的先后重新排列文末参考文献。");

    String duplicateSuggestion = ReferenceRuleComments.wordComment(citationFinding("REFERENCE_NUMBER_DUPLICATE"));
    for (Map.Entry<String, String> expected : expectedSuggestions.entrySet()) {
      String suggestion = ReferenceRuleComments.wordComment(citationFinding(expected.getKey()));
      assertEquals(expected.getValue(), suggestion, expected.getKey());
      assertFalse(duplicateSuggestion.equals(suggestion), expected.getKey());
    }
  }

  @Test
  void sharesOriginalWordReferenceCommentsAndKeepsReportRecommendationsSeparate() {
    assertEquals("参考文献：中文改为宋体，字母和数字改为 Times New Roman。",
        ReferenceRuleComments.wordComment(referenceFinding("REF-FONT", "FONT_MISMATCH", null)));
    assertEquals("参考文献少于 10 篇，请补充有效文献。",
        ReferenceRuleComments.wordComment(referenceFinding("REF-05", "REFERENCE_COUNT_TOO_LOW", null)));
    assertEquals("参考文献编号后缺少空格，请在编号后补一个普通半角空格，再接文献内容。",
        ReferenceRuleComments.wordComment(referenceFinding("REF-07",
            "REFERENCE_NUMBER_SPACING_MISMATCH", "编号后没有空格")));
    assertEquals("参考文献[7]缺少作者、出版地，请补齐。",
        ReferenceRuleComments.wordComment(referenceFinding("REF-04",
            "REFERENCE_FIELDS_MISSING", "[7] Title；缺少作者、出版地")));

    assertEquals("参考文献中文及全角标点用宋体，字母、数字及半角标点用 Times New Roman。",
        ReferenceRuleComments.reportSuggestion(referenceFinding("REF-FONT", "FONT_MISMATCH", null)));
  }

  private static ReferenceEntryModel validEntry(int number, SourceAddress source) {
    String text = "[" + number + "] Author. Title[M]. City: Press, 2024: 1-2.";
    return new ReferenceEntryModel(source, String.valueOf(number), text, "M", false,
        "Author", "Title", "City: Press", "2024", "1-2");
  }

  private static CheckResult citationFinding(String reasonCode) {
    return new CheckResult("REF-03", Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        Judgement.FAIL, null, null, reasonCode, source(0, 10));
  }

  private static CheckResult referenceFinding(String ruleId, String reasonCode, String actual) {
    return new CheckResult(ruleId, Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        Judgement.FAIL, null, actual, reasonCode, source(0, 10));
  }

  private static ReferenceAuditResult auditWithRuns(ReferenceEntryModel entry, List<RunModel> runs,
      SourceAddress paragraphSource) {
    Map<SourceAddress, ParagraphFormatting> formatting = new LinkedHashMap<>();
    formatting.put(paragraphSource, new Formatting(runs, paragraphSource));
    return ReferenceRules.audit(List.of(entry), List.of(), formatting, RULES);
  }

  private static void assertFinding(ReferenceAuditResult audit, String ruleId,
      Judgement expected, SourceAddress source) {
    CheckResult finding = audit.findings().stream()
        .filter(candidate -> candidate.ruleId().equals(ruleId))
        .findFirst().orElseThrow();
    assertEquals(expected, finding.judgement(), ruleId);
    assertEquals(source, finding.source(), ruleId);
  }

  private static CheckResult finding(ReferenceAuditResult audit, String ruleId) {
    return audit.findings().stream()
        .filter(candidate -> candidate.ruleId().equals(ruleId))
        .findFirst().orElseThrow();
  }

  private static RunModel run(String text, String asciiFont, String highAnsiFont,
      String eastAsiaFont, SourceAddress source) {
    return new RunModel(text, asciiFont, highAnsiFont, eastAsiaFont, null,
        24, null, false, null, source);
  }

  private static SourceAddress source(int start, int end) {
    return new SourceAddress("word/document.xml", List.of(0, 2, 1), start, end);
  }

  private record Formatting(List<RunModel> runs, Integer firstLineIndentTwips,
      Integer firstLineChars, Integer leftIndentTwips, Integer leftIndentChars,
      Integer rightIndentTwips, Integer hangingIndentTwips, Integer hangingIndentChars,
      Integer lineTwips, String lineRule, SourceAddress source,
      boolean firstLineEvidenceInvalid, boolean hangingEvidenceInvalid,
      boolean leftEvidenceInvalid, boolean lineSpacingEvidenceInvalid)
      implements ParagraphFormatting {
    Formatting(List<RunModel> runs, SourceAddress source) {
      this(runs, null, null, null, null, null, null, null,
          360, "auto", source, false, false, false, false);
    }
  }
}
