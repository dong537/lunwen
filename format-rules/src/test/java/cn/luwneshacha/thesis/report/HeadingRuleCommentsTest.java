package cn.luwneshacha.thesis.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.SourceAddress;
import cn.luwneshacha.thesis.rules.Applicability;
import cn.luwneshacha.thesis.rules.CheckResult;
import cn.luwneshacha.thesis.rules.ExecutionStatus;
import cn.luwneshacha.thesis.rules.Judgement;
import java.util.List;
import org.junit.jupiter.api.Test;

class HeadingRuleCommentsTest {
  private static final SourceAddress SOURCE = new SourceAddress("word/document.xml", List.of(0, 0), 0, 1);

  @Test
  void namesAndHandlesSharedHeadingRules() {
    assertTrue(HeadingRuleComments.handles("HEADING-FONT"));
    assertTrue(HeadingRuleComments.handles("HEAD-01-SPACING"));
    assertTrue(HeadingRuleComments.handles("HEAD-05-MARKER"));
    assertFalse(HeadingRuleComments.handles("BODY-FONT"));
    assertEquals("一级标题编号空格", HeadingRuleComments.ruleName("HEAD-01-SPACING"));
    assertEquals("标题字体", HeadingRuleComments.ruleName("HEADING-FONT"));
    assertEquals(null, HeadingRuleComments.ruleName("UNKNOWN"));
  }

  @Test
  void preservesTheExistingThesisAdviceForInternalNumberWhitespace() {
    CheckResult firstLevel = failure("HEAD-01-SPACING", "5.6", "5. 6",
        "HEADING_NUMBER_INTERNAL_WHITESPACE");
    CheckResult secondLevel = failure("HEAD-02-SPACING", "5.6", "5. 6",
        "HEADING_NUMBER_INTERNAL_WHITESPACE");
    CheckResult thirdLevel = failure("HEAD-03-SPACING", "5.6.1", "5. 6.1",
        "HEADING_NUMBER_INTERNAL_WHITESPACE");

    assertEquals("编号写成了“5. 6”，请删除编号内部的空格，改为“5.6”。编号与标题文字之间保留 2 个普通空格。",
        HeadingRuleComments.suggestion(firstLevel));
    assertEquals("编号写成了“5. 6”，请删除编号内部的空格，改为“5.6”。编号与标题文字之间保留一个普通空格。",
        HeadingRuleComments.suggestion(secondLevel));
    assertEquals("编号写成了“5. 6.1”，请删除编号内部的空格，改为“5.6.1”。编号与标题文字之间保留一个普通空格。",
        HeadingRuleComments.suggestion(thirdLevel));
  }

  @Test
  void correctsChapterNumbersInsteadOfQuotingTheRuleDescription() {
    for (var example : List.of(List.of("第 1章", "第1章"), List.of("第1 章", "第1章"),
        List.of("第\u200B1章", "第1章"), List.of("第\u00A0一章", "第一章"),
        List.of("第一\u3000章", "第一章"), List.of("第\u200D1章", "第1章"))) {
      String actual = example.get(0);
      String corrected = example.get(1);
      CheckResult chapter = failure("HEAD-01-SPACING", "章节序号内部不夹空格", actual,
          "HEADING_NUMBER_SPACING_MISMATCH");

      assertEquals("编号写成了“" + actual + "”，请删除编号内部的空格，改为“" + corrected
          + "”。编号与标题文字之间保留 2 个普通空格。", HeadingRuleComments.suggestion(chapter));
    }
  }

  @Test
  void preservesTheThesisAdviceForSpecialWhitespaceInsideSectionNumbers() {
    for (var example : List.of(List.of("1.\u00A01", "1.1", "HEAD-02-SPACING"),
        List.of("1\u200B.1", "1.1", "HEAD-02-SPACING"),
        List.of("1.1.\u30001", "1.1.1", "HEAD-03-SPACING"),
        List.of("1.1\u2060.1", "1.1.1", "HEAD-03-SPACING"))) {
      String actual = example.get(0);
      String corrected = example.get(1);
      CheckResult section = failure(example.get(2), corrected, actual,
          "HEADING_NUMBER_INTERNAL_WHITESPACE");

      assertEquals("编号写成了“" + actual + "”，请删除编号内部的空格，改为“" + corrected
          + "”。编号与标题文字之间保留一个普通空格。", HeadingRuleComments.suggestion(section));
    }
  }

  @Test
  void keepsOriginalThesisAdviceForLevelSpecificFontsSizesLinesAndIndentation() {
    assertEquals("一级标题：中文改为黑体，字母和数字改为 Times New Roman。",
        HeadingRuleComments.suggestion(failure("HEADING-FONT", "一级标题：黑体，数字字母 Times New Roman",
            "宋体/Arial", "FONT_MISMATCH")));
    assertEquals("二级标题：字号调整为四号（14 磅）。",
        HeadingRuleComments.suggestion(failure("HEADING-SIZE", "28", "24", "SIZE_MISMATCH")));
    assertEquals("该标题当前为1.5 倍行距。选中标题整段，在 Word 的“段落”设置中，将“行距”改为“1.5 倍行距”。",
        HeadingRuleComments.suggestion(failure("HEADING-LINE", "360 / auto", "360 / auto",
            "LINE_SPACING_MISMATCH")));
    assertEquals("三级以下标题还设置了多余的左缩进、右缩进或悬挂缩进；请清除这些额外缩进，只保留首行缩进 2 字符。",
        HeadingRuleComments.suggestion(failure("HEAD-05-INDENT", "2 chars",
            "存在额外的左缩进", "INDENT_MISMATCH")));
  }

  @Test
  void explainsSpecialHeadingSeparatorsAndLowerLevelMarkers() {
    assertEquals("编号和标题直接连在一起，需要留 2 格。请在编号后输入 2 个普通空格，再写标题。",
        HeadingRuleComments.suggestion(failure("HEAD-01-SPACING", "编号后空 2 格", "没有空格",
            "HEADING_NUMBER_SPACING_MISMATCH")));
    assertEquals("编号和标题之间用了制表符，需要留 1 格。请在编号后输入 1 个普通空格，再写标题。",
        HeadingRuleComments.suggestion(failure("HEAD-03-SPACING", "编号后空 1 格", "制表符",
            "HEADING_NUMBER_SPACING_MISMATCH")));
    assertEquals("当前标题编号使用了半角括号；请改用中文全角括号，将“(1)标题”改为“（1）标题”，保留原编号和标题文字；右括号后的顿号可选。",
        HeadingRuleComments.suggestion(failure("HEAD-05-MARKER", "（1）标题（顿号可选）",
            "(1)标题", "LOWER_HEADING_MARKER_MISMATCH")));
  }

  private static CheckResult failure(String ruleId, String expected, String actual, String reasonCode) {
    return new CheckResult(ruleId, Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        Judgement.FAIL, expected, actual, reasonCode, SOURCE);
  }
}
