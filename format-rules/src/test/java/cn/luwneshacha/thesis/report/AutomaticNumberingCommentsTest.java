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

class AutomaticNumberingCommentsTest {
  private static final SourceAddress SOURCE = new SourceAddress("word/document.xml", List.of(0, 0), 0, 1);

  @Test
  void exposesTheExistingThesisRuleLabelAndReason() {
    assertTrue(AutomaticNumberingComments.handles("NUMBERING-01"));
    assertFalse(AutomaticNumberingComments.handles("HEAD-01-SPACING"));
    assertEquals("自动编号", AutomaticNumberingComments.name("NUMBERING-01"));
    assertEquals("此处使用了自动编号；全文编号（包括标题和参考文献）必须手动输入",
        AutomaticNumberingComments.reason(finding(Judgement.FAIL, "AUTOMATIC_NUMBERING_FORBIDDEN",
            "1", "编号方式")));
    assertEquals("编号设置不完整，暂无法确认此处是否使用自动编号",
        AutomaticNumberingComments.reason(finding(Judgement.REVIEW, "AUTOMATIC_NUMBERING_UNCONFIRMED",
            "编号设置不完整", "编号方式")));
  }

  @Test
  void preservesExistingThesisSuggestionsForAutomaticNumbering() {
    assertEquals("先记下当前序号，在 Word/WPS 的“开始”中取消该段的编号或多级列表，再手动输入原序号。"
            + "参考文献写成“[1] 作者…”（编号后一个普通空格）；一级标题序数后两个普通空格；"
            + "二、三级标题编号后一个普通空格。",
        AutomaticNumberingComments.suggestion(finding(Judgement.FAIL,
            "AUTOMATIC_NUMBERING_FORBIDDEN", "1", "编号方式")));
    assertEquals("请保留此处显示的序号，仅将此处自动序号转换为普通文字，或删除该自动序号后手动输入原序号；保留周围文字。",
        AutomaticNumberingComments.suggestion(finding(Judgement.FAIL,
            "AUTOMATIC_NUMBERING_FORBIDDEN", "自动序号", "编号方式")));
    assertEquals("请在 Word/WPS 中检查此处编号；如为自动编号列表，先记下当前序号，再取消该段的编号或多级列表并手动输入原序号；"
            + "如为自动序号域，保留此处显示的序号，仅将该序号转换为普通文字。",
        AutomaticNumberingComments.suggestion(finding(Judgement.REVIEW,
            "AUTOMATIC_NUMBERING_UNCONFIRMED", "编号设置不完整", "编号方式")));
  }

  private static CheckResult finding(Judgement judgement, String reasonCode, String actual, String expected) {
    return new CheckResult("NUMBERING-01", Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        judgement, expected, actual, reasonCode, SOURCE);
  }
}
