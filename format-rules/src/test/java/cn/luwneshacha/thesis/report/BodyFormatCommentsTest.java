package cn.luwneshacha.thesis.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.luwneshacha.thesis.document.SourceAddress;
import cn.luwneshacha.thesis.rules.Applicability;
import cn.luwneshacha.thesis.rules.CheckResult;
import cn.luwneshacha.thesis.rules.ExecutionStatus;
import cn.luwneshacha.thesis.rules.Judgement;
import java.util.List;
import org.junit.jupiter.api.Test;

class BodyFormatCommentsTest {
  private static final SourceAddress SOURCE = new SourceAddress("word/document.xml", List.of(0), 0, 1);

  @Test
  void bodyFormattingSuggestionsMatchTheExistingThesisComments() {
    assertEquals("正文：中文改为宋体，字母和数字改为 Times New Roman。",
        BodyFormatComments.suggestion(result("BODY-FONT", "FONT_MISMATCH", "宋体/Times New Roman", "宋体/Arial")));
    assertEquals("正文：字号调整为小四号。",
        BodyFormatComments.suggestion(result("BODY-SIZE", "SIZE_MISMATCH", "24", "20")));
    assertEquals("正文行距不是 1.5 倍，请调整段落行距。",
        BodyFormatComments.suggestion(result("BODY-LINE", "LINE_SPACING_MISMATCH", "360 / auto", "240 / auto")));
  }

  @Test
  void bodyIndentSuggestionMatchesExistingDynamicAdvice() {
    CheckResult result = result("BODY-INDENT", "INDENT_MISMATCH", "480 twips", "420 twips");

    assertEquals("正文首行缩进约为 0.74 厘米，规范要求 2 字符（约 0.85 厘米）；"
        + "请在 Word 的“段落”设置中将“特殊格式”设为“首行”，缩进量设为 2 字符。",
        BodyFormatComments.suggestion(result));
    assertEquals(BodyFormatComments.indentSuggestion(result), BodyFormatComments.suggestion(result));
  }

  @Test
  void abstractIndentKeepsItsExistingSectionLabel() {
    CheckResult result = result("ABSTRACT-INDENT", "INDENT_TEXT_WHITESPACE", "480 twips",
        "480 twips；文字前有 2 个文字空白");

    assertEquals("摘要正文文字开头有 2 个空白字符，请删除该空白，保留段落首行缩进为 2 字符。",
        BodyFormatComments.indentSuggestion(result));
  }

  private static CheckResult result(String ruleId, String reasonCode, String expected, String actual) {
    return new CheckResult(ruleId, Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        Judgement.FAIL, expected, actual, reasonCode, SOURCE);
  }
}
