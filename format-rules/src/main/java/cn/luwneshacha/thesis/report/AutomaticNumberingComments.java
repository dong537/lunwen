package cn.luwneshacha.thesis.report;

import cn.luwneshacha.thesis.rules.CheckResult;

/** Canonical thesis rule labels and advice for automatic numbering findings. */
public final class AutomaticNumberingComments {
  private AutomaticNumberingComments() { }

  public static boolean handles(String ruleId) {
    return "NUMBERING-01".equals(ruleId);
  }

  public static String name(String ruleId) {
    return handles(ruleId) ? "自动编号" : null;
  }

  public static String reason(CheckResult result) {
    if (result == null) return "未达到学校论文格式要求";
    return switch (result.reasonCode() == null ? "" : result.reasonCode()) {
      case "AUTOMATIC_NUMBERING_FORBIDDEN" -> "此处使用了自动编号；全文编号（包括标题和参考文献）必须手动输入";
      case "AUTOMATIC_NUMBERING_UNCONFIRMED" -> "编号设置不完整，暂无法确认此处是否使用自动编号";
      default -> "未达到学校论文格式要求";
    };
  }

  public static String suggestion(CheckResult result) {
    if (result == null || !handles(result.ruleId())) return "";
    if ("AUTOMATIC_NUMBERING_FORBIDDEN".equals(result.reasonCode())) {
      if ("自动序号".equals(result.actual()) || "行内自动编号".equals(result.actual()))
        return "请保留此处显示的序号，仅将此处自动序号转换为普通文字，或删除该自动序号后手动输入原序号；保留周围文字。";
      return "先记下当前序号，在 Word/WPS 的“开始”中取消该段的编号或多级列表，再手动输入原序号。"
          + "参考文献写成“[1] 作者…”（编号后一个普通空格）；一级标题序数后两个普通空格；"
          + "二、三级标题编号后一个普通空格。";
    }
    if ("AUTOMATIC_NUMBERING_UNCONFIRMED".equals(result.reasonCode()))
      return "请在 Word/WPS 中检查此处编号；如为自动编号列表，先记下当前序号，再取消该段的编号或多级列表并手动输入原序号；"
          + "如为自动序号域，保留此处显示的序号，仅将该序号转换为普通文字。";
    return "";
  }
}
