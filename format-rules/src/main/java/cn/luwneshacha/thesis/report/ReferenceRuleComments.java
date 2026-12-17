package cn.luwneshacha.thesis.report;

import cn.luwneshacha.thesis.rules.CheckResult;

/** Canonical thesis bibliography wording shared by the thesis and handbook flows. */
public final class ReferenceRuleComments {
  private ReferenceRuleComments() {}

  public static boolean handles(String ruleId) {
    return switch (ruleId == null ? "" : ruleId) {
      case "REF-02", "REF-03", "REF-04", "REF-05", "REF-07",
          "REF-FONT", "REF-SIZE", "REF-LINE" -> true;
      default -> false;
    };
  }

  public static String name(String ruleId) {
    return switch (ruleId == null ? "" : ruleId) {
      case "REF-02" -> "参考文献类型标识";
      case "REF-03" -> "参考文献引用和顺序";
      case "REF-04" -> "参考文献著录格式";
      case "REF-05" -> "参考文献数量";
      case "REF-07" -> "参考文献编号";
      case "REF-FONT" -> "参考文献字体";
      case "REF-SIZE" -> "参考文献字号";
      case "REF-LINE" -> "参考文献行距";
      default -> "格式错误";
    };
  }

  public static String requirement(String ruleId) {
    return switch (ruleId == null ? "" : ruleId) {
      case "REF-02" -> "参考文献应按文献类型标注对应类型代码。";
      case "REF-03" -> "参考文献应与正文引用一一对应，并按首次引用顺序排列，编号不得重复。";
      case "REF-04" -> "按文献类别补齐必要著录字段，并使用规范标点。";
      case "REF-05" -> "参考文献不少于 10 篇。";
      case "REF-07" -> "参考文献编号从 [1] 开始连续排列，编号后保留一个普通半角空格。";
      case "REF-FONT" -> "中文及全角标点使用宋体，字母、数字及半角标点使用 Times New Roman。";
      case "REF-SIZE" -> "参考文献内容统一使用小四号字。";
      case "REF-LINE" -> "参考文献段落使用 1.5 倍行距。";
      default -> "按论文参考文献格式要求检查。";
    };
  }

  public static String reason(CheckResult result) {
    if (result == null) return "未达到学校论文格式要求";
    String reason = result.reasonCode() == null ? "" : result.reasonCode();
    return switch (reason) {
      case "REFERENCE_CATEGORY_MISSING" -> "参考文献缺少类型标识";
      case "REFERENCE_NOT_CITED" -> "这条参考文献没有在正文中引用";
      case "CITED_REFERENCE_MISSING" -> "正文引用没有对应的参考文献";
      case "CITATION_RANGE_MISMATCH" -> "引用范围中的编号必须都能在文末参考文献中找到对应条目";
      case "REFERENCE_ORDER_MISMATCH" -> "参考文献顺序与正文首次引用顺序不一致";
      case "CITATION_RANGE_REVIEW" -> "引用编号或范围的 XML 结构不完整，无法确认编号顺序和对应关系";
      case "REFERENCE_NUMBER_DUPLICATE" -> "参考文献编号重复";
      case "REFERENCE_COUNT_TOO_LOW" -> "参考文献少于 10 篇";
      case "REFERENCE_COUNT_EVIDENCE_INCOMPLETE" -> "存在无法解析的非空条目，无法确认参考文献数量";
      case "REFERENCE_ENTRY_UNRECOGNIZED" -> "参考文献条目无法识别，著录字段不能完整检查";
      case "REFERENCE_FIELDS_MISSING" -> "参考文献著录字段不完整或无效：" + referenceMissingFields(result);
      case "REFERENCE_NUMBER_INVALID" -> "参考文献编号格式不正确";
      case "REFERENCE_NUMBER_SEQUENCE_MISMATCH" -> "参考文献编号没有连续排列";
      case "REFERENCE_NUMBER_SPACING_MISMATCH" -> "参考文献编号与文献内容之间不是一个普通半角空格";
      case "REFERENCE_PAGE_RANGE_SPACING" -> "页码范围连接号两侧有多余空格";
      case "FONT_MISMATCH" -> "字体与规范不一致";
      case "FONT_UNKNOWN", "FORMAT_EVIDENCE_UNKNOWN" -> "字体属性未完整读取，不能确认是否符合要求";
      case "SIZE_MISMATCH" -> "字号与规范不一致";
      case "SIZE_UNKNOWN" -> "字号属性未完整读取，不能确认是否符合要求";
      case "LINE_SPACING_MISMATCH" -> "参考文献行距不是 1.5 倍";
      case "LINE_SPACING_UNKNOWN" -> "行距属性未完整读取，不能确认是否符合要求";
      default -> "格式与学校论文规范不一致";
    };
  }

  /** Original thesis Word comment wording, also used by downloadable handbook annotations. */
  public static String wordComment(CheckResult result) {
    if (result == null) return "请按学校论文参考文献格式要求检查并修正。";
    return switch (result.ruleId()) {
      case "REF-02" -> "参考文献缺少类型标识，请补充 [M]、[J] 等类别。";
      case "REF-03" -> switch (result.reasonCode() == null ? "" : result.reasonCode()) {
        case "REFERENCE_NOT_CITED" -> "这条参考文献未在正文中找到对应引用。";
        case "CITED_REFERENCE_MISSING" -> "正文引用编号在文末参考文献中没有对应条目。";
        case "CITATION_RANGE_MISMATCH" -> "检查正文中的引用范围，确保每个编号都有对应的文末参考文献。";
        case "REFERENCE_ORDER_MISMATCH" -> "请按正文第一次出现的先后重新排列文末参考文献。";
        case "REFERENCE_NUMBER_DUPLICATE" -> "检查并修正重复的参考文献编号。";
        case "CITATION_RANGE_REVIEW" -> "这组引用编号或范围不符合规范；改成连续编号，并为每个编号补上对应的文末条目。";
        default -> "请删除重复的参考文献编号，并按正文引用顺序重新排列。";
      };
      case "REF-04" -> switch (result.reasonCode() == null ? "" : result.reasonCode()) {
        case "REFERENCE_PAGE_RANGE_SPACING" -> "请删除页码范围连接号两侧的空格，写成“140-145”这样的格式。";
        case "REFERENCE_FIELDS_MISSING" -> referenceFieldsWordComment(result);
        default -> "按文献类别补齐该条目的必要信息，并统一标点格式。";
      };
      case "REF-05" -> "参考文献少于 10 篇，请补充有效文献。";
      case "REF-07" -> switch (result.reasonCode() == null ? "" : result.reasonCode()) {
        case "REFERENCE_NUMBER_SPACING_MISMATCH" -> numberSpacingWordComment(result);
        default -> "参考文献编号应从 1 开始连续排列，请检查跳号或编号格式。";
      };
      case "REF-FONT" -> "参考文献：中文改为宋体，字母和数字改为 Times New Roman。";
      case "REF-SIZE" -> "参考文献：字号调整为小四号。";
      case "REF-LINE" -> "参考文献行距不是 1.5 倍，请调整段落行距。";
      default -> "请按学校论文参考文献格式要求检查并修正。";
    };
  }

  /** Report-facing recommendation wording retained for existing thesis reports. */
  public static String reportSuggestion(CheckResult result) {
    if (result == null) return "请按学校论文参考文献格式要求检查并修正。";
    return switch (result.ruleId()) {
      case "REF-02" -> "参考文献缺少类型标识，请补充 [M]、[J] 等类别。";
      case "REF-03" -> switch (result.reasonCode() == null ? "" : result.reasonCode()) {
        case "REFERENCE_NOT_CITED" -> "为这条文献补充正文引用；如不再使用，请删除该条目。";
        case "CITED_REFERENCE_MISSING" -> "为正文中的引用编号补充对应的文末条目。";
        case "CITATION_RANGE_MISMATCH" -> "检查正文中的引用范围，确保每个编号都有对应的文末参考文献。";
        case "REFERENCE_ORDER_MISMATCH" -> "按文献在正文中首次出现的顺序重新排列编号。";
        case "REFERENCE_NUMBER_DUPLICATE" -> "检查并修正重复的参考文献编号。";
        default -> "逐个核对引用编号与文末条目，并按首次出现顺序排列。";
      };
      case "REF-04" -> switch (result.reasonCode() == null ? "" : result.reasonCode()) {
        case "REFERENCE_PAGE_RANGE_SPACING" -> "请删除页码范围连接号两侧的空格，写成“140-145”这样的格式。";
        case "REFERENCE_FIELDS_MISSING" -> "请按该文献类型补齐或修正：" + referenceMissingFields(result) + "。";
        default -> "按文献类别补齐该条目的必要信息，并统一标点格式。";
      };
      case "REF-05" -> "REFERENCE_COUNT_EVIDENCE_INCOMPLETE".equals(result.reasonCode())
          ? "请逐条核对参考文献候选和编号，确认有效参考文献不少于 10 篇。"
          : "参考文献少于 10 篇，请补充有效文献。";
      case "REF-07" -> switch (result.reasonCode() == null ? "" : result.reasonCode()) {
        case "REFERENCE_NUMBER_SPACING_MISMATCH" -> numberSpacingSuggestion(result);
        default -> "参考文献编号应从 1 开始连续排列，请检查跳号或编号格式。";
      };
      case "REF-FONT" -> "参考文献中文及全角标点用宋体，字母、数字及半角标点用 Times New Roman。";
      case "REF-SIZE" -> "参考文献内容统一使用小四号字。";
      case "REF-LINE" -> "将参考文献段落行距调整为 1.5 倍。";
      default -> "请按学校论文参考文献格式要求检查并修正。";
    };
  }

  private static String numberSpacingSuggestion(CheckResult result) {
    String actual = result.actual() == null ? "" : result.actual();
    if (actual.contains("没有空格"))
      return "参考文献编号后缺少空格；请在编号后补一个普通半角空格，再接作者姓名。";
    java.util.regex.Matcher repeatedSpaces = java.util.regex.Pattern
        .compile("连续 (\\d+) 个普通半角空格").matcher(actual);
    if (repeatedSpaces.find())
      return "参考文献编号后有 " + repeatedSpaces.group(1)
          + " 个普通半角空格；请删去多余空格，只保留一个，再接作者姓名。";
    if (actual.contains("空白字符不符合要求"))
      return "参考文献编号后使用的空白符号不符合要求；请换成一个普通半角空格，再接作者姓名。";
    return "参考文献编号与作者姓名之间只保留一个普通半角空格。";
  }

  private static String numberSpacingWordComment(CheckResult result) {
    String actual = result.actual() == null ? "" : result.actual();
    if (actual.contains("没有空格"))
      return "参考文献编号后缺少空格，请在编号后补一个普通半角空格，再接文献内容。";
    java.util.regex.Matcher repeatedSpaces = java.util.regex.Pattern
        .compile("连续 (\\d+) 个普通半角空格").matcher(actual);
    if (repeatedSpaces.find())
      return "参考文献编号后有 " + repeatedSpaces.group(1)
          + " 个普通半角空格，请删除多余空格，只保留一个普通半角空格，再接文献内容。";
    return "参考文献编号后的空白数量或形式不符合要求，请删除原空白，只保留一个普通半角空格，再接文献内容。";
  }

  private static String referenceFieldsWordComment(CheckResult result) {
    String actual = result.actual();
    String marker = "；缺少";
    int missingFieldsStart = actual == null ? -1 : actual.lastIndexOf(marker);
    if (missingFieldsStart < 0)
      return "这条参考文献字段不完整，请按文献类型补齐实际缺少的字段。";
    String missingFields = actual.substring(missingFieldsStart + marker.length()).strip();
    if (missingFields.isEmpty())
      return "这条参考文献字段不完整，请按文献类型补齐实际缺少的字段。";
    java.util.regex.Matcher number = java.util.regex.Pattern
        .compile("^[\\s\\p{Zs}]*([\\[［]\\d+[\\]］])")
        .matcher(actual.substring(0, missingFieldsStart));
    String subject = number.find() ? "参考文献" + number.group(1) : "这条参考文献";
    return subject + "缺少" + missingFields + "，请补齐。";
  }

  private static String referenceMissingFields(CheckResult result) {
    String actual = result.actual();
    String marker = "；缺少";
    int start = actual == null ? -1 : actual.lastIndexOf(marker);
    return start < 0 ? "该文献类型要求的著录字段" : actual.substring(start + marker.length()).strip();
  }
}
