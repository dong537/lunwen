package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.HeadingFormatting;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class HeadingRulesTest {
  private static final SourceAddress SOURCE = new SourceAddress("word/document.xml", List.of(0, 0), 0, 30);
  private final HeadingRules rules = new HeadingRules(new ParagraphFormatChecker());

  @Test
  void classifiesTextStylesAndAutomaticNumberingWithOutlineEvidence() {
    assertEquals(1, rules.headingLevel(heading("绪论", "Heading1", null, false, null)));
    assertEquals(2, rules.headingLevel(heading("研究背景", null, 1, true, "1.1")));
    assertEquals(3, rules.headingLevel(heading("三级标题", null, 2, true, "1.1.1")));
    assertEquals(0, rules.headingLevel(heading("正文", null, 0, false, null)),
        "outline level alone is insufficient heading evidence");
  }

  @Test
  void checksStyleClassifiedHeadingsWithTheThesisFontSizeAndLineRules() {
    var paragraph = heading("1.1 研究背景", null, null, false, null,
        "宋体", "宋体", "宋体", 28, 240, "auto");

    var results = rules.check(paragraph, RuleSet.schoolV1());

    assertTrue(results.stream().anyMatch(result -> "HEADING-FONT".equals(result.ruleId())
        && result.judgement() == Judgement.FAIL));
    assertTrue(results.stream().anyMatch(result -> "HEADING-LINE".equals(result.ruleId())
        && result.judgement() == Judgement.FAIL));
    assertTrue(results.stream().anyMatch(result -> "HEAD-02-SPACING".equals(result.ruleId())
        && result.judgement() == Judgement.PASS));
  }

  @Test
  void checksAllThreeNumberedHeadingLevelsAgainstTheirOwnFormattingContract() {
    var chapter = heading("第1章  绪论", null, null, false, null,
        "黑体", "Times New Roman", "Times New Roman", 32, 240, "auto", "center", 0);
    var section = heading("1.1 研究背景", null, null, false, null,
        "黑体", "Times New Roman", "Times New Roman", 28, 360, "auto", "left", 0);
    var subsection = heading("1.1.1 研究意义", null, null, false, null,
        "黑体", "Times New Roman", "Times New Roman", 24, 360, "auto", "left", 200);

    assertLevelPasses(chapter, 1, "HEAD-01-SPACING");
    assertLevelPasses(section, 2, "HEAD-02-SPACING");
    assertLevelPasses(subsection, 3, "HEAD-03-SPACING");
  }

  @Test
  void reportsLevelSpecificFontSizeAlignmentSpacingLineAndIndentFailures() {
    var chapter = heading("第1章 绪论", null, null, false, null,
        "宋体", "Arial", "Arial", 24, 240, "auto", "left", 0);
    var section = heading("1.1研究背景", null, null, false, null,
        "宋体", "Arial", "Arial", 24, 240, "auto", "left", 0);
    var subsection = heading("1.1.1研究意义", null, null, false, null,
        "宋体", "Arial", "Arial", 28, 240, "auto", "left", 0);

    assertHasFailures(chapter, "HEADING-FONT", "HEADING-SIZE", "HEAD-01-ALIGNMENT", "HEAD-01-SPACING");
    assertHasFailures(section, "HEADING-FONT", "HEADING-SIZE", "HEADING-LINE", "HEAD-02-SPACING");
    assertHasFailures(subsection, "HEADING-FONT", "HEADING-SIZE", "HEADING-LINE", "HEAD-03-INDENT",
        "HEAD-03-SPACING");
  }

  @Test
  void keepsLiteralHeadingSpacesInTheSharedSourceText() {
    var paragraph = heading("1.1\t研究背景", null, null, false, null);

    var spacing = rules.check(paragraph, RuleSet.schoolV1()).stream()
        .filter(result -> "HEAD-02-SPACING".equals(result.ruleId())).findFirst().orElseThrow();

    assertEquals(Judgement.FAIL, spacing.judgement());
    assertEquals("word/document.xml", spacing.source().partName());
  }

  @Test
  void rejectsWhitespaceInsideChapterTitles() {
    for (String text : List.of("第 1章  系统设计", "第1 章  系统设计", "第\u200B1章  系统设计",
        "第\u00A0一章  系统设计", "第一\u3000章  系统设计", "第\u200D1章  系统设计")) {
      var spacing = rules.check(heading(text, null, null, false, null), RuleSet.schoolV1()).stream()
          .filter(result -> "HEAD-01-SPACING".equals(result.ruleId())).findFirst().orElseThrow();

      assertEquals(Judgement.FAIL, spacing.judgement(), text);
      assertEquals("HEADING_NUMBER_SPACING_MISMATCH", spacing.reasonCode(), text);
      assertTrue(spacing.actual().startsWith("第") && spacing.actual().endsWith("章"), spacing.toString());
    }
  }

  @Test
  void recognizesAndRejectsAllHeadingSeparatorsInsideSectionNumbers() {
    for (String separator : List.of("\u00A0", "\u3000", "\u200B", " ", "\t", "\u200C",
        "\u200D", "\u2060", "\uFEFF")) {
      for (String number : List.of("1." + separator + "1", "1" + separator + ".1",
          "1.1." + separator + "1", "1.1" + separator + ".1")) {
        int level = number.chars().filter(character -> character == '.').count() == 1 ? 2 : 3;
        String corrected = level == 2 ? "1.1" : "1.1.1";
        for (String title : List.of(" 标题", "标题")) {
          String text = number + title;
          var paragraph = heading(text, null, null, false, null);

          assertEquals(level, rules.headingLevel(paragraph), text);
          var spacing = rules.check(paragraph, RuleSet.schoolV1()).stream()
              .filter(result -> ("HEAD-0" + level + "-SPACING").equals(result.ruleId()))
              .findFirst().orElseThrow();
          assertEquals(Judgement.FAIL, spacing.judgement(), text);
          assertEquals("HEADING_NUMBER_INTERNAL_WHITESPACE", spacing.reasonCode(), text);
          assertEquals(number, spacing.actual(), text);
          assertEquals(corrected, spacing.expected(), text);
          assertEquals(SOURCE.start() + number.indexOf(separator), spacing.source().start(), text);
          assertEquals(spacing.source().start() + separator.length(), spacing.source().end(), text);
        }
      }
    }
  }

  @Test
  void identifiesInternalWhitespaceEvenWhenTheTitleImmediatelyFollowsTheNumber() {
    String text = "  1. 1标题";
    var source = new SourceAddress("word/document.xml", List.of(2, 1), 17, 17 + text.length());
    var run = new RunModel(text, "Times New Roman", "Times New Roman", "黑体",
        null, 28, null, false, null, source);

    var spacing = rules.checkEmbeddedHeading(List.of(run), source, 2).stream()
        .filter(result -> "HEAD-02-SPACING".equals(result.ruleId())).findFirst().orElseThrow();

    assertEquals(Judgement.FAIL, spacing.judgement());
    assertEquals("HEADING_NUMBER_INTERNAL_WHITESPACE", spacing.reasonCode());
    assertEquals("1.1", spacing.expected());
    assertEquals("1. 1", spacing.actual());
    assertEquals(new SourceAddress("word/document.xml", List.of(2, 1), 21, 22), spacing.source());
  }

  @Test
  void keepsDatesBareNumbersAndNumericListsOutsideTheHeadingClassification() {
    for (String text : List.of("2026.12月份开始实施项目", "1.1", "1.\u00A01", "1.1.1",
        "1.2.3.4", "1. 2. 3. 4", "1.1 123")) {
      assertEquals(0, rules.headingLevel(heading(text, null, null, false, null)), text);
    }
  }

  private static HeadingFormatting heading(String text, String styleId, Integer outlineLevel,
      boolean automaticNumbering, String numberingLabel) {
    return heading(text, styleId, outlineLevel, automaticNumbering, numberingLabel,
        "黑体", "Times New Roman", "Times New Roman", 28, 360, "auto");
  }

  private static HeadingFormatting heading(String text, String styleId, Integer outlineLevel,
      boolean automaticNumbering, String numberingLabel, String eastAsiaFont, String asciiFont,
      String highAnsiFont, Integer size, Integer lineTwips, String lineRule) {
    return heading(text, styleId, outlineLevel, automaticNumbering, numberingLabel,
        eastAsiaFont, asciiFont, highAnsiFont, size, lineTwips, lineRule, "center", 0);
  }

  private static HeadingFormatting heading(String text, String styleId, Integer outlineLevel,
      boolean automaticNumbering, String numberingLabel, String eastAsiaFont, String asciiFont,
      String highAnsiFont, Integer size, Integer lineTwips, String lineRule, String alignment,
      Integer firstLineChars) {
    var run = new RunModel(text, asciiFont, highAnsiFont, eastAsiaFont,
        null, size, null, false, null, SOURCE);
    return new HeadingFormatting() {
      @Override public Integer outlineLevel() { return outlineLevel; }
      @Override public String alignment() { return alignment; }
      @Override public String paragraphStyleId() { return styleId; }
      @Override public String paragraphStyleName() { return null; }
      @Override public boolean automaticNumberingActive() { return automaticNumbering; }
      @Override public String numberingLabel() { return numberingLabel; }
      @Override public List<RunModel> runs() { return List.of(run); }
      @Override public Integer firstLineIndentTwips() { return firstLineChars == null ? null : firstLineChars * 24; }
      @Override public Integer firstLineChars() { return firstLineChars; }
      @Override public Integer leftIndentTwips() { return 0; }
      @Override public Integer leftIndentChars() { return 0; }
      @Override public Integer rightIndentTwips() { return 0; }
      @Override public Integer hangingIndentTwips() { return 0; }
      @Override public Integer hangingIndentChars() { return 0; }
      @Override public Integer lineTwips() { return lineTwips; }
      @Override public String lineRule() { return lineRule; }
      @Override public SourceAddress source() { return SOURCE; }
      @Override public boolean firstLineEvidenceInvalid() { return false; }
      @Override public boolean hangingEvidenceInvalid() { return false; }
      @Override public boolean leftEvidenceInvalid() { return false; }
      @Override public boolean lineSpacingEvidenceInvalid() { return false; }
    };
  }

  private void assertLevelPasses(HeadingFormatting heading, int level, String spacingRuleId) {
    var results = rules.check(heading, RuleSet.schoolV1());
    assertEquals(level, rules.headingLevel(heading));
    assertTrue(results.stream().filter(result -> result.judgement() == Judgement.FAIL).toList().isEmpty(),
        results.toString());
    assertTrue(results.stream().filter(result -> result.judgement() == Judgement.REVIEW).toList().isEmpty(),
        results.toString());
    assertTrue(results.stream().anyMatch(result -> spacingRuleId.equals(result.ruleId())
        && result.judgement() == Judgement.PASS), results.toString());
  }

  private void assertHasFailures(HeadingFormatting heading, String... expectedRuleIds) {
    var failures = rules.check(heading, RuleSet.schoolV1()).stream()
        .filter(result -> result.judgement() == Judgement.FAIL)
        .map(CheckResult::ruleId).toList();
    for (String expectedRuleId : expectedRuleIds)
      assertTrue(failures.contains(expectedRuleId), expectedRuleId + " missing in " + failures);
  }
}
