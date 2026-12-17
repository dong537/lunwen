package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class ParagraphFormatCheckerTest {
  private static final SourceAddress SOURCE = new SourceAddress("word/document.xml", List.of(0), 0, 8);
  private final ParagraphFormatChecker checker = new ParagraphFormatChecker();

  @Test
  void knownAsciiMismatchStillFailsWhenEastAsianFontIsUnknown() {
    var result = font("系统 ESP32", "宋体", "宋体", null, null);

    assertEquals(Judgement.FAIL, result.judgement());
    assertEquals("FONT_MISMATCH", result.reasonCode());
    assertTrue(result.actual().contains("ascii=宋体"), result.actual());
  }

  @Test
  void knownEastAsianMismatchStillFailsWhenAsciiFontIsUnknown() {
    var result = font("系统 ESP32", null, null, "Arial", null);

    assertEquals(Judgement.FAIL, result.judgement());
    assertEquals("FONT_MISMATCH", result.reasonCode());
  }

  @Test
  void knownComplexScriptMismatchStillFailsWhenEastAsianFontIsUnknown() {
    var result = font("系统 العربية", null, null, null, "Arial");

    assertEquals(Judgement.FAIL, result.judgement());
    assertEquals("FONT_MISMATCH", result.reasonCode());
  }

  @Test
  void matchingKnownFontsWithAnUnknownRequiredSlotRemainReview() {
    assertEquals(Judgement.REVIEW, font("系统 ESP32", "Times New Roman", null, null, null).judgement());
  }

  @Test
  void unknownRequiredHighAnsiFontIsReviewRatherThanMismatch() {
    var result = font("café", "Times New Roman", null, null, null);

    assertEquals(Judgement.REVIEW, result.judgement());
    assertEquals("FONT_UNKNOWN", result.reasonCode());
  }

  @Test
  void unusedFontSlotsDoNotRequireEvidence() {
    assertEquals(Judgement.PASS, font("ESP32 (1)", "Times New Roman", null, null, null).judgement());
    assertEquals(Judgement.PASS, font("中文（括号）", null, null, "宋体", null).judgement());
  }

  private CheckResult font(String text, String ascii, String highAnsi, String eastAsia, String complex) {
    return checker.checkFont(new RunModel(text, ascii, highAnsi, eastAsia, complex, 24, false, null, SOURCE),
        RuleSet.schoolV1(), "BODY-FONT");
  }
}
