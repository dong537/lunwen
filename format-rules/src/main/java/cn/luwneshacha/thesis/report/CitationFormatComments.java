package cn.luwneshacha.thesis.report;

import cn.luwneshacha.thesis.rules.CheckResult;

/** Existing thesis Word comment for citation typography, shared by all document types. */
public final class CitationFormatComments {
  private CitationFormatComments() { }

  public static String wordComment(CheckResult result) {
    return "CITATION_FORMAT_UNKNOWN".equals(result.reasonCode())
        ? "这处引用的字体或字号属性未完整读取，请设为小四号 Times New Roman，并设为上标。"
        : "引用编号请设为小四号 Times New Roman，并设置为上标。";
  }
}
