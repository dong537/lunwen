package cn.luwneshacha.thesis.rules;

import cn.luwneshacha.thesis.document.HeadingFormatting;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Owns heading classification and heading-specific formatting checks.
 *
 * <p>{@link HeadingDocumentRuleModule} owns document traversal and state; this
 * checker evaluates one paragraph so heading checks share paragraph-format
 * evidence with the other modules.</p>
 */
public final class HeadingRules {
  private static final Pattern TOC_ENTRY = Pattern.compile(".+(?:\\.{2,}|……+|\\t|[\\p{Zs}]{2,})\\s*\\d+$");
  private static final String HEADING_SEPARATOR =
      "[\\p{javaWhitespace}\\p{Z}\\u200B\\u200C\\u200D\\u2060\\uFEFF]";
  private static final Pattern NUMBERED_HEADING_PREFIX =
      Pattern.compile("^(\\d+(?:" + HEADING_SEPARATOR + "*\\." + HEADING_SEPARATOR
          + "*\\d+){1,2})(.*)$");
  private static final Pattern YEAR_MONTH_PROSE_PREFIX = Pattern.compile("^(?:19|20)\\d{2}\\.\\d{1,2}(?=\\p{IsHan})");
  private static final Pattern HEADING_STYLE = Pattern.compile("(?i)^(?:heading|标题)([1-3])$");

  private final ParagraphFormatChecker paragraphFormatChecker;

  public HeadingRules(ParagraphFormatChecker paragraphFormatChecker) {
    this.paragraphFormatChecker = paragraphFormatChecker;
  }

  public List<CheckResult> check(HeadingFormatting paragraph, RuleSet rules) {
    return check(paragraph, rules, ignored -> { });
  }

  /** Reports each invoked check while its input heading/run is still in scope. */
  public List<CheckResult> check(HeadingFormatting paragraph, RuleSet rules,
      Consumer<CheckResult> candidate) {
    var results = new ArrayList<CheckResult>();
    String text = paragraphText(paragraph.runs());
    if (!TOC_ENTRY.matcher(text).matches()) {
      int level = headingLevel(paragraph);
      if (level > 0) {
        if (level <= 3) {
          if (level == 1) add(results, candidate, checkHeadingAlignment(paragraph));
          for (RunModel run : paragraph.runs()) {
            if (!run.text().isBlank()) add(results, candidate, checkHeadingFont(run, level));
            // Spaces occupy visible width in a heading, so keep checking their
            // explicit size even though they do not select a font slot.
            if (!run.text().isEmpty()) add(results, candidate, checkHeadingSize(run, level));
          }
          if (level == 2 || level == 3) {
            add(results, candidate, paragraphFormatChecker.checkLineSpacing("HEADING-LINE", paragraph));
          }
          if (level == 3) {
            add(results, candidate,
                paragraphFormatChecker.checkIndent(paragraph, rules, "HEAD-03-INDENT"));
          }
        }
        // Only literal numbers have text separators to check. The separate policy module
        // rejects generated numbers; bullet formatting must not hide a literal heading.
        if (hasHeadingNumber(level, text)) {
          add(results, candidate, checkHeadingNumberSpacing(
              paragraph.runs(), paragraph.source(), level, text));
        }
      }
      if (level == 0 && isLowerHeading(text)) {
        boolean markerMatches = text.matches("^（\\d+）(?:、)?[^\\p{P}\\p{S}\\s].{0,79}$");
        add(results, candidate, result("HEAD-05-MARKER", "（1）标题（顿号可选）", text,
            markerMatches ? "" : "LOWER_HEADING_MARKER_MISMATCH",
            markerMatches ? Judgement.PASS : Judgement.FAIL, paragraph.source()));
        for (RunModel run : paragraph.runs()) {
          if (run.text().isBlank()) continue;
          add(results, candidate, paragraphFormatChecker.checkFont(run, rules, "HEAD-05-FONT"));
          add(results, candidate, paragraphFormatChecker.checkSize(run, rules, "HEAD-05-SIZE"));
        }
        add(results, candidate, paragraphFormatChecker.checkExactFirstLineIndent(paragraph,
            rules.expectedFirstLineChars(), 420, "HEAD-05-INDENT"));
        add(results, candidate, paragraphFormatChecker.checkLineSpacing("HEAD-05-LINE", paragraph));
      }
    }
    return List.copyOf(results);
  }

  private static void add(List<CheckResult> results, Consumer<CheckResult> candidate,
      CheckResult checked) {
    candidate.accept(checked);
    results.add(checked);
  }

  public int headingLevel(HeadingFormatting paragraph) {
    String text = paragraphText(paragraph.runs());
    if (isSummaryTitle(text)) return 0;
    if ("结论".equals(text.strip()) || "结论与展望".equals(text.strip())) {
      Integer outlineLevel = paragraph.outlineLevel();
      boolean hasOutlineEvidence = outlineLevel != null && outlineLevel >= 0 && outlineLevel < 3;
      boolean hasNumberingEvidence = paragraph.automaticNumberingActive()
          && paragraph.numberingLabel() != null && !paragraph.numberingLabel().isBlank();
      return hasOutlineEvidence || headingStyleLevel(paragraph) > 0 || hasNumberingEvidence ? 1 : 0;
    }
    if (TOC_ENTRY.matcher(text).matches()) return 0;
    if (isChapterHeading(text)) return 1;
    if (isUnnumberedIntroductionHeading(text) && hasHeadingEvidence(paragraph)) return 1;
    if (isYearMonthProse(paragraph, text)) return 0;
    int numericLevel = numericHeadingLevel(text);
    if (numericLevel > 0) return numericLevel;
    if (paragraph.outlineLevel() != null && paragraph.outlineLevel() >= 0 && paragraph.outlineLevel() < 3
        && paragraph.automaticNumberingActive() && paragraph.numberingLabel() != null
        && (paragraph.numberingLabel().matches("\\d+(?:\\.\\d+)*")
            || paragraph.numberingLabel().matches("第\\d+章"))) return paragraph.outlineLevel() + 1;
    return headingStyleLevel(paragraph);
  }

  /** A joined title has no independent paragraph properties yet; only check its own characters. */
  public List<CheckResult> checkEmbeddedHeading(List<RunModel> runs, SourceAddress source, int level) {
    var results = new ArrayList<CheckResult>();
    String text = paragraphText(runs);
    for (RunModel run : runs) {
      if (run.text().isBlank()) continue;
      results.add(checkHeadingFont(run, level));
      results.add(checkHeadingSize(run, level));
    }
    results.add(checkHeadingNumberSpacing(runs, source, level, text));
    return List.copyOf(results);
  }

  private int headingStyleLevel(HeadingFormatting paragraph) {
    int styleIdLevel = headingStyleLevel(paragraph.paragraphStyleId());
    return styleIdLevel > 0 ? styleIdLevel : headingStyleLevel(paragraph.paragraphStyleName());
  }

  private int headingStyleLevel(String styleNameOrId) {
    if (styleNameOrId == null) return 0;
    Matcher matcher = HEADING_STYLE.matcher(styleNameOrId.replaceAll("\\s+", "").strip());
    return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
  }

  public boolean hasHeadingEvidence(HeadingFormatting paragraph) {
    return headingStyleLevel(paragraph) > 0
        || Integer.valueOf(0).equals(paragraph.outlineLevel())
        || paragraph.automaticNumberingActive();
  }

  private boolean isUnnumberedIntroductionHeading(String text) {
    String compact = text == null ? "" : text.codePoints()
        .filter(codePoint -> !Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)
            && codePoint != 0x200B && codePoint != 0x200C && codePoint != 0x200D
            && codePoint != 0x2060 && codePoint != 0xFEFF)
        .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
        .toString();
    return compact.equals("绪论") || compact.equals("引言");
  }

  private boolean isYearMonthProse(HeadingFormatting paragraph, String text) {
    return !paragraph.automaticNumberingActive()
        && headingStyleLevel(paragraph) == 0
        && YEAR_MONTH_PROSE_PREFIX.matcher(text).find();
  }

  private CheckResult checkHeadingAlignment(HeadingFormatting paragraph) {
    if (paragraph.alignment() == null)
      return result("HEAD-01-ALIGNMENT", "center", "unknown", "ALIGNMENT_UNKNOWN",
          Judgement.REVIEW, paragraph.source());
    boolean matches = "center".equalsIgnoreCase(paragraph.alignment());
    return result("HEAD-01-ALIGNMENT", "center", paragraph.alignment(),
        matches ? "" : "HEADING_ALIGNMENT_MISMATCH",
        matches ? Judgement.PASS : Judgement.FAIL, paragraph.source());
  }

  private int numericHeadingLevel(String text) {
    Matcher matcher = NUMBERED_HEADING_PREFIX.matcher(text);
    if (!matcher.matches()) return 0;
    String suffix = matcher.group(2);
    int offset = 0;
    while (offset < suffix.length()) {
      int codePoint = suffix.codePointAt(offset);
      if (!isHeadingSeparator(codePoint)) break;
      offset += Character.charCount(codePoint);
    }
    if (offset == suffix.length()) return 0;
    int firstTitleCodePoint = suffix.codePointAt(offset);
    boolean startsWithLetter = isHeadingLetter(firstTitleCodePoint);
    boolean separatedTitleContainsLetters = offset > 0
        && suffix.codePoints().anyMatch(this::isHeadingLetter);
    if (!startsWithLetter && !separatedTitleContainsLetters) return 0;
    return matcher.group(1).chars().filter(character -> character == '.').count() == 1 ? 2 : 3;
  }

  private boolean isHeadingLetter(int codePoint) {
    Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
    return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.LATIN;
  }

  private boolean isHeadingSeparator(int codePoint) {
    return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
        || codePoint == 0x200B || codePoint == 0x200C || codePoint == 0x200D
        || codePoint == 0x2060 || codePoint == 0xFEFF;
  }

  public CheckResult checkHeadingFont(RunModel run, int level) {
    return checkHeadingFont(run, level, "HEADING-FONT");
  }

  public CheckResult checkHeadingFont(RunModel run, int level, String ruleId) {
    String headingLevel = level == 1 ? "一级标题" : level == 2 ? "二级标题" : "三级标题";
    CheckResult checked = paragraphFormatChecker.checkFont(run, "黑体", "Times New Roman", ruleId);
    return new CheckResult(checked.ruleId(), checked.applicability(), checked.executionStatus(),
        checked.judgement(), headingLevel + "：黑体，数字字母 Times New Roman", checked.actual(),
        checked.reasonCode(), checked.source(), checked.contextSource());
  }

  private CheckResult checkHeadingSize(RunModel run, int level) {
    int expected = level == 1 ? 32 : level == 2 ? 28 : 24;
    return paragraphFormatChecker.checkExpectedSize(run, expected, "HEADING-SIZE");
  }

  private boolean hasHeadingNumber(int level, String text) {
    if (level == 1) return text.replaceAll("[\\u200B\\u200C\\u200D\\u2060\\uFEFF]", "").matches("^第.+?章.*$");
    Matcher number = NUMBERED_HEADING_PREFIX.matcher(text);
    return number.matches()
        && number.group(1).chars().filter(character -> character == '.').count() == level - 1;
  }

  private CheckResult checkHeadingNumberSpacing(List<RunModel> runs, SourceAddress source, int level, String text) {
    Matcher internalWhitespace = NUMBERED_HEADING_PREFIX.matcher(text);
    if (internalWhitespace.matches()
        && internalWhitespace.group(1).codePoints().anyMatch(this::isHeadingSeparator)) {
      String actual = internalWhitespace.group(1);
      int badWhitespace = firstWhitespaceIndex(actual);
      return result(level == 1 ? "HEAD-01-SPACING" : "HEAD-0" + level + "-SPACING",
          actual.replaceAll(HEADING_SEPARATOR, ""), actual, "HEADING_NUMBER_INTERNAL_WHITESPACE",
          Judgement.FAIL, sourceRange(runs, source,
              internalWhitespace.start(1) + badWhitespace,
              internalWhitespace.start(1) + badWhitespace + 1));
    }
    Matcher chapterNumber = Pattern.compile(
        "^(第[0-9一二三四五六七八九十百千万零〇\\s\\p{Zs}\\u200B\\u200C\\u200D\\u2060\\uFEFF]+章)(.*)$")
        .matcher(text);
    if (level == 1 && chapterNumber.matches()
        && chapterNumber.group(1).codePoints().anyMatch(this::isHeadingSeparator)) {
      String actual = chapterNumber.group(1);
      int badWhitespace = firstWhitespaceIndex(actual);
      return result("HEAD-01-SPACING", "章节序号内部不夹空格", actual,
          "HEADING_NUMBER_SPACING_MISMATCH", Judgement.FAIL,
          sourceRange(runs, source, chapterNumber.start(1) + badWhitespace,
              chapterNumber.start(1) + badWhitespace + 1));
    }
    Pattern numberPattern = level == 1
        ? Pattern.compile("^(第.+?章)(.*)$")
        : Pattern.compile("^(\\d+(?:\\.\\d+){" + (level - 1) + "})(.*)$");
    Matcher numberMatcher = numberPattern.matcher(text);
    int expected = level == 1 ? 2 : 1;
    int spaces = -1;
    boolean invalidSeparator = false;
    String separatorDescription = null;
    int badSeparatorStart = -1;
    int badSeparatorEnd = -1;
    int missingSeparatorPoint = 0;
    if (numberMatcher.matches()) {
      String suffix = numberMatcher.group(2);
      int suffixStart = numberMatcher.start(2);
      missingSeparatorPoint = suffixStart;
      spaces = 0;
      while (spaces < suffix.length()) {
        int codePoint = suffix.codePointAt(spaces);
        if (!isHeadingSeparator(codePoint)) break;
        if (codePoint != 0x20) {
          invalidSeparator = true;
          if (badSeparatorStart < 0) {
            badSeparatorStart = suffixStart + spaces;
            badSeparatorEnd = badSeparatorStart + Character.charCount(codePoint);
          }
        }
        spaces += Character.charCount(codePoint);
      }
      if (badSeparatorStart < 0 && spaces > expected) {
        badSeparatorStart = suffixStart + whitespaceOffset(suffix, expected);
        badSeparatorEnd = badSeparatorStart + 1;
      }
      separatorDescription = describeHeadingSeparator(suffix);
    }
    if (separatorDescription == null)
      separatorDescription = spaces < 0 ? "编号设置的空白无法确认" : spaces + " 个空格";
    if (invalidSeparator || spaces != expected)
      return result(level == 1 ? "HEAD-01-SPACING" : "HEAD-0" + level + "-SPACING",
          "编号后空 " + expected + " 格", separatorDescription, "HEADING_NUMBER_SPACING_MISMATCH",
          Judgement.FAIL, badSeparatorStart >= 0
              ? sourceRange(runs, source, badSeparatorStart, badSeparatorEnd)
              : pointRange(runs, source, missingSeparatorPoint));
    return result(level == 1 ? "HEAD-01-SPACING" : "HEAD-0" + level + "-SPACING",
        "编号后空 " + expected + " 格", String.valueOf(spaces), "", Judgement.PASS, source);
  }

  private String describeHeadingSeparator(String suffix) {
    if (suffix.isEmpty()) return "没有空格";
    int index = 0;
    int count = 0;
    String description = null;
    while (index < suffix.length()) {
      int codePoint = suffix.codePointAt(index);
      boolean separator = Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
          || codePoint == 0x200B || codePoint == 0x200C || codePoint == 0x200D
          || codePoint == 0x2060 || codePoint == 0xFEFF;
      if (!separator) break;
      count++;
      String current = switch (codePoint) {
        case 0x20 -> "普通空格";
        case 0x09 -> "制表符";
        case 0x3000 -> "全角空格";
        case 0x00A0 -> "不换行空格";
        default -> "看不见的空白";
      };
      description = description == null || description.equals(current) ? current : "不同类型的空白";
      index += Character.charCount(codePoint);
    }
    if (count == 0) return "没有空格";
    if (count == 1 && !"看不见的空白".equals(description)) return description;
    return count + " 个" + description;
  }

  private int firstWhitespaceIndex(String text) {
    for (int index = 0; index < text.length();) {
      int codePoint = text.codePointAt(index);
      if (isHeadingSeparator(codePoint)) return index;
      index += Character.charCount(codePoint);
    }
    return 0;
  }

  private int whitespaceOffset(String text, int ordinarySpaceCount) {
    int spaces = 0;
    for (int index = 0; index < text.length();) {
      int codePoint = text.codePointAt(index);
      if (!isHeadingSeparator(codePoint)) break;
      if (spaces >= ordinarySpaceCount) return index;
      spaces++;
      index += Character.charCount(codePoint);
    }
    return text.length();
  }

  private SourceAddress sourceRange(List<RunModel> runs, SourceAddress source, int start, int end) {
    int trimOffset = leadingTrimLength(runs);
    return new SourceAddress(source.partName(), source.elementPath(),
        source.start() + trimOffset + start, source.start() + trimOffset + end);
  }

  private SourceAddress pointRange(List<RunModel> runs, SourceAddress source, int offset) {
    return sourceRange(runs, source, offset, offset);
  }

  private int leadingTrimLength(List<RunModel> runs) {
    String rawText = runs.stream().map(RunModel::text).reduce("", String::concat);
    int offset = 0;
    while (offset < rawText.length() && rawText.charAt(offset) <= ' ') offset++;
    return offset;
  }

  public boolean isLowerHeading(String text) {
    return text.matches("^(?:（\\d+）|\\(\\d+\\))[、.，,]?\\S.{0,79}$")
        && !text.matches(".*[；;。！？]$");
  }

  private boolean isChapterHeading(String text) {
    String normalized = text == null ? "" : text.replaceAll("[\\s\\p{Zs}\\u200B\\u200C\\u200D\\u2060\\uFEFF]+", "");
    return normalized.matches("^第[0-9一二三四五六七八九十百千零〇]+章.+$")
        && (text == null || !text.matches(".*[；;。！？]$"))
        && !TOC_ENTRY.matcher(text).matches();
  }

  private boolean isSummaryTitle(String text) {
    if (text == null) return false;
    String compact = text.codePoints()
        .filter(codePoint -> !Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)
            && codePoint != 0x200B && codePoint != 0x200C && codePoint != 0x200D
            && codePoint != 0x2060 && codePoint != 0xFEFF)
        .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
        .toString();
    return "总结".equals(compact);
  }

  private String paragraphText(List<RunModel> runs) {
    return runs.stream().map(RunModel::text).reduce("", String::concat).trim();
  }

  private CheckResult result(String ruleId, String expected, String actual, String reason,
      Judgement judgement, cn.luwneshacha.thesis.document.SourceAddress source) {
    return new CheckResult(ruleId, Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        judgement, expected, actual, reason, source);
  }
}
