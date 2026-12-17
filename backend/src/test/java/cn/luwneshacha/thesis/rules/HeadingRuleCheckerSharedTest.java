package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class HeadingRuleCheckerSharedTest {
  private final HeadingRuleChecker checker = new HeadingRuleChecker(new ParagraphFormatChecker());
  private static final SourceAddress SOURCE = new SourceAddress("word/document.xml", List.of(0, 1), 0, 20);

  @Test
  void detectsWrongFontOnStandaloneHeadingBrackets() {
    var fullWidth = new RunModel("（", "Times New Roman", "宋体", null, 28, false, SOURCE);
    var halfWidth = new RunModel("(", "宋体", "黑体", null, 28, false, SOURCE);

    assertEquals(Judgement.FAIL, checker.checkHeadingFont(fullWidth, 2).judgement());
    assertEquals(Judgement.FAIL, checker.checkHeadingFont(halfWidth, 2).judgement());
  }

  @Test
  void confirmedWrongEnglishFontIsNotHiddenByUnknownChineseFont() {
    var mixed = new RunModel("中文Esp32", "宋体", null, null, 28, false, SOURCE);

    assertEquals(Judgement.FAIL, checker.checkHeadingFont(mixed, 2).judgement());
  }

  @Test
  void checksExplicitSizeOnPureWhitespaceRunInsideNumberedHeading() {
    var numberSource = new SourceAddress("word/document.xml", List.of(0, 1), 0, 3);
    var spaceSource = new SourceAddress("word/document.xml", List.of(0, 1), 3, 4);
    var titleSource = new SourceAddress("word/document.xml", List.of(0, 1), 4, 8);
    var runs = List.of(
        new RunModel("1.1", "Times New Roman", "黑体", null, 28, false, numberSource),
        new RunModel(" ", "Times New Roman", "黑体", null, 24, false, spaceSource),
        new RunModel("研究背景", "Times New Roman", "黑体", null, 28, false, titleSource));
    var paragraph = new ParagraphModel(runs, 480, 0, 0, 360, "auto", SOURCE, 200, null, "left");

    var results = checker.check(paragraph, RuleSet.schoolV1(), false, false);
    var whitespaceSize = results.stream()
        .filter(result -> "HEADING-SIZE".equals(result.ruleId()))
        .filter(result -> spaceSource.equals(result.source())).findFirst().orElseThrow();

    assertEquals(Judgement.FAIL, whitespaceSize.judgement());
    assertEquals("28", whitespaceSize.expected());
    assertEquals("24", whitespaceSize.actual());
    assertTrue(results.stream().anyMatch(result -> "HEAD-02-SPACING".equals(result.ruleId())
        && result.judgement() == Judgement.PASS), results.toString());
  }

  @Test
  void rejectsSpacesInsideArabicChapterNumbersAtTheActualWhitespace() {
    for (String text : List.of("第 1章  系统设计", "第1 章  系统设计")) {
      var spacing = checker.check(paragraph(text), RuleSet.schoolV1(), false, false).stream()
          .filter(result -> "HEAD-01-SPACING".equals(result.ruleId()))
          .findFirst().orElseThrow();

      assertEquals(Judgement.FAIL, spacing.judgement(), text);
      assertEquals("HEADING_NUMBER_SPACING_MISMATCH", spacing.reasonCode(), text);
      int whitespace = text.indexOf(' ');
      assertEquals(new SourceAddress(SOURCE.partName(), SOURCE.elementPath(),
          SOURCE.start() + whitespace, SOURCE.start() + whitespace + 1), spacing.source(), text);
    }
  }

  @Test
  void keepsThesisTableAndNamedSectionExclusions() {
    var paragraph = paragraph("1.1研究背景");
    assertTrue(checker.check(paragraph, RuleSet.schoolV1(), true, false).isEmpty());
    assertTrue(checker.check(paragraph, RuleSet.schoolV1(), false, true).isEmpty());
    assertTrue(checker.check(paragraph, RuleSet.schoolV1(), false, false).stream()
        .anyMatch(result -> "HEAD-02-SPACING".equals(result.ruleId())
            && result.judgement() == Judgement.FAIL));
  }

  private static ParagraphModel paragraph(String text) {
    return new ParagraphModel(List.of(new RunModel(text, "Times New Roman", "黑体", null,
        28, false, SOURCE)), 480, 0, 0, 360, "auto", SOURCE, 200, null, "left");
  }
}
