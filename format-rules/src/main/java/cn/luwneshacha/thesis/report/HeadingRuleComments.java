package cn.luwneshacha.thesis.report;

import cn.luwneshacha.thesis.rules.CheckResult;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Canonical thesis heading advice shared by thesis and handbook annotations. */
public final class HeadingRuleComments {
  private HeadingRuleComments() { }

  public static boolean handles(String ruleId) {
    return switch (ruleId == null ? "" : ruleId) {
      case "HEAD-01-ALIGNMENT", "HEAD-01-SPACING", "HEAD-02-SPACING", "HEAD-03-SPACING",
          "HEAD-03-INDENT", "HEAD-05-FONT", "HEAD-05-MARKER", "HEAD-05-SIZE", "HEAD-05-LINE",
          "HEAD-05-INDENT", "HEADING-FONT", "HEADING-SIZE", "HEADING-LINE" -> true;
      default -> false;
    };
  }

  public static String ruleName(String ruleId) {
    return switch (ruleId == null ? "" : ruleId) {
      case "HEAD-01-ALIGNMENT" -> "一级标题对齐";
      case "HEAD-01-SPACING" -> "一级标题编号空格";
      case "HEAD-02-SPACING" -> "二级标题编号空格";
      case "HEAD-03-SPACING" -> "三级标题编号空格";
      case "HEAD-03-INDENT" -> "三级标题缩进";
      case "HEAD-05-FONT" -> "三级以下标题字体";
      case "HEAD-05-MARKER" -> "三级以下标题编号";
      case "HEAD-05-SIZE" -> "三级以下标题字号";
      case "HEAD-05-LINE" -> "三级以下标题行距";
      case "HEAD-05-INDENT" -> "三级以下标题缩进";
      case "HEADING-FONT" -> "标题字体";
      case "HEADING-SIZE" -> "标题字号";
      case "HEADING-LINE" -> "标题行距";
      default -> null;
    };
  }

  /** Returns the original thesis Word comment for a heading finding. */
  public static String suggestion(CheckResult result) {
    if (result == null || !handles(result.ruleId())) return "";
    return switch (result.ruleId()) {
      case "HEAD-01-ALIGNMENT" -> "将一级标题段落设为居中。";
      case "HEAD-01-SPACING", "HEAD-02-SPACING", "HEAD-03-SPACING" -> headingSpacingSuggestion(result);
      case "HEAD-03-INDENT" -> "三级标题：首行缩进调整为 2 字符。";
      case "HEAD-05-FONT" -> "三级以下标题：中文改为宋体，字母和数字改为 Times New Roman。";
      case "HEAD-05-MARKER" -> lowerHeadingMarkerSuggestion(result);
      case "HEAD-05-SIZE" -> "三级以下标题：字号调整为小四号。";
      case "HEAD-05-LINE" -> "三级以下标题：段落行距调整为 1.5 倍。";
      case "HEAD-05-INDENT" -> result.actual() != null && result.actual().contains("存在额外的左缩进")
          ? "三级以下标题还设置了多余的左缩进、右缩进或悬挂缩进；请清除这些额外缩进，只保留首行缩进 2 字符。"
          : "三级以下标题：首行缩进调整为 2 字符。";
      case "HEADING-FONT" -> headingFontSuggestion(result);
      case "HEADING-SIZE" -> headingSizeSuggestion(result);
      case "HEADING-LINE" -> "该标题当前为" + lineSpacingValue(result.actual())
          + "。选中标题整段，在 Word 的“段落”设置中，将“行距”改为“1.5 倍行距”。";
      default -> "";
    };
  }

  private static String headingSpacingSuggestion(CheckResult result) {
    boolean chapterNumberWhitespace = "章节序号内部不夹空格".equals(result.expected());
    if ("HEADING_NUMBER_INTERNAL_WHITESPACE".equals(result.reasonCode()) || chapterNumberWhitespace) {
      String correctedNumber = chapterNumberWhitespace
          ? safe(result.actual()).replaceAll("[\\p{javaWhitespace}\\p{Z}\\u200B\\u200C\\u200D\\u2060\\uFEFF]+", "")
          : safe(result.expected());
      String separatorAdvice = "HEAD-01-SPACING".equals(result.ruleId())
          ? "编号与标题文字之间保留 2 个普通空格。"
          : "编号与标题文字之间保留一个普通空格。";
      return "编号写成了“" + safe(result.actual()) + "”，请删除编号内部的空格，改为“"
          + correctedNumber + "”。" + separatorAdvice;
    }
    int expectedSpaces = "HEAD-01-SPACING".equals(result.ruleId()) ? 2 : 1;
    String evidence = result.actual();
    String reason = switch (evidence == null ? "" : evidence) {
      case "没有空格" -> "编号和标题直接连在一起";
      case "制表符" -> "编号和标题之间用了制表符";
      case "全角空格" -> "编号和标题之间用了全角空格";
      case "不换行空格" -> "编号和标题之间用了特殊空格";
      case "看不见的空白" -> "编号和标题之间混入了看不见的空白字符";
      case "混合空白（普通空格、制表符）" -> "编号和标题之间混用了空格和制表符";
      default -> evidence != null && evidence.contains("看不见的空白")
          ? "编号和标题之间混入了看不见的空白字符"
          : evidence != null && evidence.contains("多个普通空格")
          ? "编号和标题之间的普通空格数量不对"
          : "编号和标题之间的间隔不符合要求";
    };
    String recommendation = "请在编号后输入 " + expectedSpaces + " 个普通空格，再写标题。";
    return reason + "，需要留 " + expectedSpaces + " 格。" + recommendation;
  }

  private static String headingSizeSuggestion(CheckResult result) {
    return switch (result.expected() == null ? "" : result.expected()) {
      case "32" -> "一级标题：字号调整为三号（16 磅）。";
      case "28" -> "二级标题：字号调整为四号（14 磅）。";
      case "24" -> "三级标题：字号调整为小四号（12 磅）。";
      default -> "本级标题：按标题层级调整字号。";
    };
  }

  private static String headingFontSuggestion(CheckResult result) {
    String expected = result.expected();
    if (expected != null) {
      if (expected.startsWith("一级标题")) return "一级标题：中文改为黑体，字母和数字改为 Times New Roman。";
      if (expected.startsWith("二级标题")) return "二级标题：中文改为黑体，字母和数字改为 Times New Roman。";
      if (expected.startsWith("三级标题")) return "三级标题：中文改为黑体，字母和数字改为 Times New Roman。";
    }
    return "按标题层级设置中文黑体、字母和数字 Times New Roman。";
  }

  private static String lowerHeadingMarkerSuggestion(CheckResult result) {
    String actual = result.actual() == null ? "" : result.actual().strip();
    Matcher marker = Pattern.compile("^[（(](\\d+)[）)](.*)$").matcher(actual);
    if (marker.matches()) {
      String corrected = "（" + marker.group(1) + "）" + marker.group(2);
      if (!corrected.equals(actual)
          && corrected.matches("^（\\d+）(?:、)?[^\\p{P}\\p{S}\\s].{0,79}$"))
        return "当前标题编号使用了半角括号；请改用中文全角括号，将“" + actual + "”改为“"
            + corrected + "”，保留原编号和标题文字；右括号后的顿号可选。";
    }
    return "三级以下标题编号应使用中文全角括号，右括号后可直接接标题或加一个顿号；请保留原编号和标题文字，清除不符合该格式的分隔符。";
  }

  private static String lineSpacingValue(String value) {
    if (value == null) return "未读取到";
    String[] parts = value.split(" / ", 2);
    if (parts.length != 2) return value;
    try {
      BigInteger line = new BigInteger(parts[0]);
      return switch (parts[1]) {
        case "auto" -> {
          BigInteger divisor = BigInteger.valueOf(240);
          BigInteger gcd = line.abs().gcd(divisor);
          BigInteger numerator = line.divide(gcd);
          BigInteger denominator = divisor.divide(gcd);
          String ratio = finiteDecimalRatio(numerator, denominator);
          yield (ratio == null ? numerator + "/" + denominator : ratio) + " 倍行距";
        }
        case "exact" -> exactLineSpacingValue(line, "固定值");
        case "atLeast" -> exactLineSpacingValue(line, "最小值");
        default -> value;
      };
    } catch (NumberFormatException error) {
      return value;
    }
  }

  private static String exactLineSpacingValue(BigInteger twips, String label) {
    String points = new BigDecimal(twips).divide(new BigDecimal("20"))
        .stripTrailingZeros().toPlainString();
    return label + " " + points + " 磅";
  }

  private static String finiteDecimalRatio(BigInteger numerator, BigInteger denominator) {
    try {
      return new BigDecimal(numerator).divide(new BigDecimal(denominator))
          .stripTrailingZeros().toPlainString();
    } catch (ArithmeticException nonTerminatingDecimal) {
      return null;
    }
  }

  private static String safe(String value) {
    return value == null ? "" : value;
  }
}
