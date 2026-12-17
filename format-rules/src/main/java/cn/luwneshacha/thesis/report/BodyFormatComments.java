package cn.luwneshacha.thesis.report;

import cn.luwneshacha.thesis.rules.CheckResult;

/** Existing thesis body-format annotation text shared by all document types. */
public final class BodyFormatComments {
  private BodyFormatComments() { }

  public static String suggestion(CheckResult result) {
    return switch (result.ruleId()) {
      case "BODY-FONT" -> "正文：中文改为宋体，字母和数字改为 Times New Roman。";
      case "BODY-SIZE" -> "正文：字号调整为小四号。";
      case "BODY-INDENT", "ABSTRACT-INDENT" -> indentSuggestion(result);
      case "BODY-LINE" -> "正文行距不是 1.5 倍，请调整段落行距。";
      default -> "";
    };
  }

  public static String indentSuggestion(CheckResult result) {
    String section = "ABSTRACT-INDENT".equals(result.ruleId()) ? "摘要正文" : "正文";
    String actual = result.actual() == null ? "" : result.actual();
    java.util.regex.Matcher count = java.util.regex.Pattern
        .compile("文字前有 (\\d+) 个文字空白").matcher(actual);
    if (count.find()) {
      String quantity = count.group(1);
      if ("INDENT_TEXT_WHITESPACE".equals(result.reasonCode()))
        return section + "文字开头有 " + quantity + " 个空白字符，请删除该空白，保留段落首行缩进为 2 字符。";
      String measuredIndent = indentMeasurement(actual, result.expected());
      return section + "段首有 " + quantity + " 个空白，" + measuredIndent
          + "请删掉这些空白，并在段落设置中将首行缩进调整为 2 字符。";
    }
    java.util.regex.Matcher overallLeft = java.util.regex.Pattern
        .compile("整体左缩进 (\\d+) twips").matcher(actual);
    if (overallLeft.find()) {
      int twips = Integer.parseInt(overallLeft.group(1));
      return section + "没有设置首行缩进；当前设置的是整体左缩进约为 "
          + twipsToCentimeters(twips) + " 厘米，不能替代首行缩进。请在 Word 的“段落”设置中把“特殊格式”设为“首行”，并将首行缩进设为 2 字符。";
    }
    java.util.regex.Matcher overallLeftChars = java.util.regex.Pattern
        .compile("整体左缩进 (\\d+) chars").matcher(actual);
    if (overallLeftChars.find()) {
      int hundredthsOfCharacter = Integer.parseInt(overallLeftChars.group(1));
      return section + "没有设置首行缩进；当前设置的是整体左缩进 "
          + (hundredthsOfCharacter / 100.0) + " 字符，不能替代首行缩进。请在 Word 的“段落”设置中把“特殊格式”设为“首行”，并将首行缩进设为 2 字符。";
    }
    String measuredIndent = indentMeasurement(actual, result.expected());
    return section + measuredIndent
        + "请在 Word 的“段落”设置中将“特殊格式”设为“首行”，缩进量设为 2 字符。";
  }

  private static String indentMeasurement(String actual, String expected) {
    Integer actualTwips = indentTwips(actual);
    Integer expectedTwips = indentTwips(expected);
    if (actualTwips != null && expectedTwips != null) {
      return "首行缩进约为 " + twipsToCentimeters(actualTwips) + " 厘米，规范要求 2 字符（约 "
          + twipsToCentimeters(expectedTwips) + " 厘米）；";
    }
    java.util.regex.Matcher actualChars = java.util.regex.Pattern.compile("(-?\\d+) chars").matcher(actual);
    if (actualChars.find()) {
      try {
        java.math.BigDecimal chars = new java.math.BigDecimal(actualChars.group(1))
            .divide(new java.math.BigDecimal("100"));
        return "首行缩进为 " + chars.stripTrailingZeros().toPlainString()
            + " 字符，规范要求 2 字符；";
      } catch (NumberFormatException ignored) {
        return "首行缩进未达到规范要求的 2 字符；";
      }
    }
    if ("0".equals(actual) || "未设置首行缩进".equals(actual))
      return "本段没有设置首行缩进，规范要求 2 字符；";
    return "首行缩进未达到规范要求的 2 字符；";
  }

  private static Integer indentTwips(String value) {
    java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(-?\\d+) twips").matcher(value);
    if (!matcher.find()) return null;
    try {
      return Integer.valueOf(matcher.group(1));
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  private static String twipsToCentimeters(int twips) {
    return new java.math.BigDecimal(twips).multiply(new java.math.BigDecimal("2.54"))
        .divide(new java.math.BigDecimal("1440"), 2, java.math.RoundingMode.HALF_UP)
        .toPlainString();
  }
}
