package cn.luwneshacha.thesis.rules;

import cn.luwneshacha.thesis.document.ReferenceEntryModel;
import cn.luwneshacha.thesis.document.ReferencePublicationText;
import cn.luwneshacha.thesis.document.ParagraphFormatting;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import cn.luwneshacha.thesis.document.UnparsedReference;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared bibliography checks used by the thesis and handbook inspection flows. */
public final class ReferenceRules {
  private static final Pattern JOURNAL_ISSUE = Pattern.compile(
      "((?:19|20)\\d{2})\\s*[,，]\\s*(?:\\d+\\s*)?[（(]\\s*\\d+\\s*[）)](?=[\\s\\p{Zs}]*(?:[:：.。．,，;；]|$))");
  private static final Pattern CATEGORY_MARKER = Pattern.compile(
      "[\\[［]([A-ZＡ-Ｚ]+(?:[/／][A-ZＡ-Ｚ]+)?)[\\]］](?=[\\s\\p{Zs}]*(?:[.。．]|//|$))");
  private static final Pattern NEWSPAPER_DATE = Pattern.compile(
      "(?<![\\d-－])((?:19|20)\\d{2})[-－](\\d{1,2})[-－](\\d{1,2})(?![\\d-－])");
  private static final Pattern NEWSPAPER_EDITION = Pattern.compile(
      "[\\s\\p{Zs}]*[（(](\\d{1,3})[）)]");
  private static final Pattern TEXTUAL_REFERENCE_NUMBER = Pattern.compile("^\\s*[\\[［](\\d+)[\\]］](.*)$", Pattern.DOTALL);
  private static final Pattern PAGE_RANGE_SPACING = Pattern.compile(
      "\\d+(?:[\\s\\p{Zs}]+[-－]|[-－][\\s\\p{Zs}]+)\\d+");

  public static ReferenceAuditResult audit(List<ReferenceEntryModel> references,
      List<UnparsedReference> unparsed, Map<SourceAddress, ? extends ParagraphFormatting> formattingBySource,
      RuleSet rules) {
    return audit(references, unparsed, formattingBySource, rules, null);
  }

  /**
   * Audits an explicitly identified reference section. The section source is needed only
   * when the section exists but contains no entry candidates, so REF-05 can report zero.
   */
  public static ReferenceAuditResult audit(List<ReferenceEntryModel> references,
      List<UnparsedReference> unparsed, Map<SourceAddress, ? extends ParagraphFormatting> formattingBySource,
      RuleSet rules, SourceAddress sectionSource) {
    if (references == null || unparsed == null || formattingBySource == null || rules == null)
      throw new IllegalArgumentException("reference audit inputs are required");
    var findings = new ArrayList<CheckResult>();
    findings.addAll(checkEntries(references));
    checkCollection(references, unparsed, sectionSource, findings);

    int referenceCount = references.size();
    int unparsedCount = unparsed.size();
    var coverage = new LinkedHashMap<String, RuleCoverage>();
    int candidates = referenceCount + unparsedCount;
    int unknownFieldEvidence = (int) references.stream()
        .filter(reference -> reference.category() == null || reference.category().isBlank()
            || reference.needsReview()).count() + unparsedCount;
    int unknownNumberEvidence = (int) references.stream()
        .filter(reference -> reference.needsReview()
            || !reference.automaticNumbering() && matchedTextualNumber(reference) == null)
        .count() + unparsedCount;
    coverage.put("REF-02", new RuleCoverage(candidates,
        candidates - (int) references.stream().filter(ReferenceEntryModel::needsReview).count()
            - unparsedCount, (int) references.stream().filter(ReferenceEntryModel::needsReview).count()
                + unparsedCount));
    int unknownCollectionNumbers = (int) references.stream()
        .filter(reference -> reference.needsReview() || reference.number() == null
            || reference.number().isBlank()).count() + unparsedCount;
    coverage.put("REF-03", new RuleCoverage(candidates,
        candidates - unknownCollectionNumbers, unknownCollectionNumbers));
    coverage.put("REF-04", new RuleCoverage(candidates, candidates - unknownFieldEvidence, unknownFieldEvidence));
    int countCandidates = candidates == 0 && sectionSource == null ? 0 : 1;
    int countUnknown = hasUncertainCountEvidence(references, unparsed) ? 1 : 0;
    coverage.put("REF-05", new RuleCoverage(countCandidates, countCandidates - countUnknown,
        countUnknown));
    coverage.put("REF-07", new RuleCoverage(candidates, candidates - unknownNumberEvidence,
        unknownNumberEvidence));
    coverage.putAll(checkFormatting(references, formattingBySource, rules, findings));
    return new ReferenceAuditResult(references, findings, coverage, unparsed);
  }

  private static Map<String, RuleCoverage> checkFormatting(List<ReferenceEntryModel> references,
      Map<SourceAddress, ? extends ParagraphFormatting> formattingBySource, RuleSet rules,
      List<CheckResult> findings) {
    int fontCandidates = 0, fontUnknown = 0;
    int sizeCandidates = 0, sizeUnknown = 0;
    int lineCandidates = 0, lineUnknown = 0;
    var checkedParagraphs = new HashSet<String>();
    var checker = new ParagraphFormatChecker();
    for (ReferenceEntryModel reference : references) {
      ParagraphFormatting paragraph = findFormatting(formattingBySource, reference.source());
      if (paragraph == null) {
        fontCandidates++;
        fontUnknown++;
        sizeCandidates++;
        sizeUnknown++;
        lineCandidates++;
        lineUnknown++;
        findings.add(review("REF-FONT", rules.expectedEastAsiaFont() + "/" + rules.expectedLatinFont(),
            "unknown", "FORMAT_EVIDENCE_UNKNOWN", reference.source()));
        findings.add(review("REF-SIZE", String.valueOf(rules.expectedSizeHalfPoints()),
            "unknown", "SIZE_UNKNOWN", reference.source()));
        findings.add(review("REF-LINE", "360 / auto", "unknown",
            "LINE_SPACING_UNKNOWN", reference.source()));
        continue;
      }
      String paragraphKey = sourceKey(paragraph.source());
      if (!checkedParagraphs.add(paragraphKey)) continue;
      if (paragraph.runs().isEmpty()) {
        fontCandidates++;
        fontUnknown++;
        sizeCandidates++;
        sizeUnknown++;
        findings.add(review("REF-FONT", rules.expectedEastAsiaFont() + "/" + rules.expectedLatinFont(),
            "unknown", "FONT_UNKNOWN", paragraph.source()));
        findings.add(review("REF-SIZE", String.valueOf(rules.expectedSizeHalfPoints()),
            "unknown", "SIZE_UNKNOWN", paragraph.source()));
      }
      for (RunModel run : paragraph.runs()) {
        fontCandidates++;
        sizeCandidates++;
        CheckResult font = checkReferenceFont(checker, run, rules);
        CheckResult size = checker.checkSize(run, rules, "REF-SIZE");
        if (font.judgement() == Judgement.REVIEW) fontUnknown++;
        if (size.judgement() == Judgement.REVIEW) sizeUnknown++;
        if (font.judgement() != Judgement.PASS) findings.add(font);
        if (size.judgement() != Judgement.PASS) findings.add(size);
      }
      lineCandidates++;
      CheckResult line = checker.checkLineSpacing("REF-LINE", paragraph);
      if (line.judgement() == Judgement.REVIEW) lineUnknown++;
      if (line.judgement() != Judgement.PASS) findings.add(line);
    }
    return Map.of(
        "REF-FONT", new RuleCoverage(fontCandidates, fontCandidates - fontUnknown, fontUnknown),
        "REF-SIZE", new RuleCoverage(sizeCandidates, sizeCandidates - sizeUnknown, sizeUnknown),
        "REF-LINE", new RuleCoverage(lineCandidates, lineCandidates - lineUnknown, lineUnknown));
  }

  private static ParagraphFormatting findFormatting(
      Map<SourceAddress, ? extends ParagraphFormatting> formattingBySource, SourceAddress source) {
    if (source == null) return null;
    for (Map.Entry<SourceAddress, ? extends ParagraphFormatting> entry : formattingBySource.entrySet()) {
      if (sameParagraph(entry.getKey(), source)) return entry.getValue();
    }
    return null;
  }

  private static boolean sameParagraph(SourceAddress left, SourceAddress right) {
    return left != null && right != null && left.partName().equals(right.partName())
        && left.elementPath().equals(right.elementPath());
  }

  private static String sourceKey(SourceAddress source) {
    return source == null ? "unknown" : source.partName() + "#" + source.elementPath();
  }

  private static CheckResult checkReferenceFont(ParagraphFormatChecker checker, RunModel run,
      RuleSet rules) {
    String effectiveEastAsiaFont = effectiveEastAsiaFont(run);
    RunModel effectiveRun = new RunModel(run.text(), run.asciiFont(), run.highAnsiFont(),
        effectiveEastAsiaFont, run.complexFont(), run.fontSizeHalfPoints(),
        run.complexFontSizeHalfPoints(), run.bold(), run.verticalAlignment(), run.source());
    CheckResult basic = checker.checkFont(effectiveRun, rules, "REF-FONT");
    String text = run.text() == null ? "" : run.text();
    boolean eastAsianPunctuation = text.codePoints()
        .anyMatch(ParagraphFormatChecker::isEastAsianPunctuation);
    boolean asciiPunctuation = text.codePoints().anyMatch(ReferenceRules::isAsciiPunctuation);
    boolean unicodeHalfWidthPunctuation = text.codePoints()
        .anyMatch(ReferenceRules::isUnicodeHalfWidthPunctuation);
    if (!eastAsianPunctuation && !asciiPunctuation && !unicodeHalfWidthPunctuation) return basic;
    var actualFonts = new ArrayList<String>();
    if (eastAsianPunctuation) actualFonts.add("中文及全角标点字体=" + readableFont(effectiveEastAsiaFont));
    if (asciiPunctuation) actualFonts.add("普通半角标点字体=" + run.asciiFont());
    if (unicodeHalfWidthPunctuation) actualFonts.add("半角标点字体=" + readableFont(effectiveEastAsiaFont));
    String actual = String.join("，", actualFonts);
    boolean eastAsianMismatch = eastAsianPunctuation && effectiveEastAsiaFont != null
        && !ParagraphFormatChecker.matchesChineseFont(rules.expectedEastAsiaFont(), effectiveEastAsiaFont);
    boolean halfWidthMismatch = asciiPunctuation && run.asciiFont() != null
        && !rules.expectedLatinFont().equals(run.asciiFont());
    boolean unicodeHalfWidthMismatch = unicodeHalfWidthPunctuation && effectiveEastAsiaFont != null
        && !rules.expectedLatinFont().equals(effectiveEastAsiaFont);
    if (eastAsianMismatch || halfWidthMismatch || unicodeHalfWidthMismatch)
      return new CheckResult("REF-FONT", Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
          Judgement.FAIL, rules.expectedEastAsiaFont() + "/" + rules.expectedLatinFont(), actual,
          "FONT_MISMATCH", run.source());
    if (basic.judgement() == Judgement.FAIL) return basic;
    if ((eastAsianPunctuation && effectiveEastAsiaFont == null)
        || (asciiPunctuation && run.asciiFont() == null)
        || (unicodeHalfWidthPunctuation && effectiveEastAsiaFont == null))
      return review("REF-FONT", rules.expectedEastAsiaFont() + "/" + rules.expectedLatinFont(),
          actual, "FONT_UNKNOWN", run.source());
    return basic;
  }

  private static String effectiveEastAsiaFont(RunModel run) {
    if (!"Times New Roman".equals(run.eastAsiaFont())) return run.eastAsiaFont();
    if (run.asciiFont() == null || run.highAnsiFont() == null) return null;
    return run.asciiFont().equals(run.highAnsiFont()) ? run.asciiFont() : run.eastAsiaFont();
  }

  private static String readableFont(String font) {
    return font == null ? "无法确认" : font;
  }

  private static boolean isAsciiPunctuation(int codePoint) {
    return codePoint >= 0x21 && codePoint <= 0x7E && isPunctuation(codePoint);
  }

  private static boolean isUnicodeHalfWidthPunctuation(int codePoint) {
    return codePoint >= 0xFF61 && codePoint <= 0xFF65 && isPunctuation(codePoint);
  }

  private static boolean isPunctuation(int codePoint) {
    int type = Character.getType(codePoint);
    return type == Character.CONNECTOR_PUNCTUATION || type == Character.DASH_PUNCTUATION
        || type == Character.START_PUNCTUATION || type == Character.END_PUNCTUATION
        || type == Character.INITIAL_QUOTE_PUNCTUATION || type == Character.FINAL_QUOTE_PUNCTUATION
        || type == Character.OTHER_PUNCTUATION;
  }

  private static void checkCollection(List<ReferenceEntryModel> references,
      List<UnparsedReference> unparsed, SourceAddress sectionSource, List<CheckResult> findings) {
    ReferenceEntryModel uncertainEntry = references.stream()
        .filter(ReferenceEntryModel::countUncertain).findFirst().orElse(null);
    if (!unparsed.isEmpty() || uncertainEntry != null) {
      SourceAddress incompleteSource = !unparsed.isEmpty()
          ? unparsed.get(0).source() : uncertainEntry.source();
      long incompleteCount = unparsed.size()
          + references.stream().filter(ReferenceEntryModel::countUncertain).count();
      findings.add(review("REF-05", "至少 10 条可核实参考文献",
          "已解析 " + references.size() + " 条；存在 " + incompleteCount + " 条篇数证据不完整的候选",
          "REFERENCE_COUNT_EVIDENCE_INCOMPLETE", incompleteSource));
      for (UnparsedReference candidate : unparsed) {
        findings.add(review("REF-04", "可识别的文献著录字段", candidate.text(),
            "REFERENCE_ENTRY_UNRECOGNIZED", candidate.source()));
      }
    } else if (!references.isEmpty() && references.size() < 10) {
      findings.add(fail("REF-05", "10", String.valueOf(references.size()),
          "REFERENCE_COUNT_TOO_LOW", references.get(0).source()));
    } else if (references.isEmpty() && sectionSource != null) {
      findings.add(fail("REF-05", "10", "0", "REFERENCE_COUNT_TOO_LOW", sectionSource));
    }
    var seen = new HashSet<String>();
    for (ReferenceEntryModel reference : references) {
      String number = reference.number();
      if (number != null && !number.isBlank() && !seen.add(number))
        findings.add(fail("REF-03", "unique", number,
            "REFERENCE_NUMBER_DUPLICATE", reference.source()));
      if (reference.category() == null || reference.category().isBlank())
        findings.add(fail("REF-02", "M/J/D/C/N/R/S/P/Z/EB/OL", null,
            "REFERENCE_CATEGORY_MISSING", reference.source()));
    }
  }

  private static boolean hasUncertainCountEvidence(List<ReferenceEntryModel> references,
      List<UnparsedReference> unparsed) {
    return !unparsed.isEmpty() || references.stream().anyMatch(ReferenceEntryModel::countUncertain);
  }

  private static CheckResult review(String ruleId, String expected, String actual,
      String reason, SourceAddress source) {
    return new CheckResult(ruleId, Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        Judgement.REVIEW, expected, actual, reason, source);
  }

  private static List<CheckResult> checkEntries(List<ReferenceEntryModel> references) {
    var results = new ArrayList<CheckResult>();
    int expectedNumber = 1;
    for (ReferenceEntryModel reference : references) {
      String expected = String.valueOf(expectedNumber);
      String actual = reference.number();
      if (actual == null || actual.isBlank() || !actual.matches("[1-9][0-9]*")) {
        results.add(fail("REF-07", String.valueOf(expectedNumber), reference.number(),
            "REFERENCE_NUMBER_INVALID", reference.source()));
      } else if (!expected.equals(actual)) {
        results.add(fail("REF-07", String.valueOf(expectedNumber), reference.number(),
            "REFERENCE_NUMBER_SEQUENCE_MISMATCH", reference.source()));
      }
      checkNumberSpacing(results, reference);
      checkPageRangeSpacing(results, reference);
      checkFields(results, reference);
      // Advance by entry position even after malformed or skipped numbers.
      expectedNumber++;
    }
    return List.copyOf(results);
  }

  /** A bibliography label must be followed by exactly one ordinary U+0020 space. */
  private static void checkNumberSpacing(List<CheckResult> results, ReferenceEntryModel reference) {
    // Generated labels are validated by the document-wide automatic-numbering rule.
    // This rule only checks a literal [n] whose separator exists in paragraph text.
    if (reference.automaticNumbering()) return;
    Matcher matcher = matchedTextualNumber(reference);
    if (matcher == null) return;
    String separatorAndContent = matcher.group(2);
    if (!hasExactlyOneOrdinarySpace(separatorAndContent)) {
      results.add(fail("REF-07", "编号后一个普通半角空格", describeSpacing(separatorAndContent),
          "REFERENCE_NUMBER_SPACING_MISMATCH", spacingSource(reference, matcher, separatorAndContent)));
    }
  }

  private static Matcher matchedTextualNumber(ReferenceEntryModel reference) {
    if (reference.number() == null || reference.number().isBlank() || reference.text() == null)
      return null;
    Matcher matcher = TEXTUAL_REFERENCE_NUMBER.matcher(reference.text());
    return matcher.matches() && reference.number().equals(matcher.group(1)) ? matcher : null;
  }

  private static SourceAddress spacingSource(ReferenceEntryModel reference, Matcher matcher,
      String separatorAndContent) {
    int whitespaceLength = 0;
    while (whitespaceLength < separatorAndContent.length()) {
      int codePoint = separatorAndContent.codePointAt(whitespaceLength);
      if (!isWhitespace(codePoint)) break;
      whitespaceLength += Character.charCount(codePoint);
    }

    int rangeStart = matcher.start(2);
    int rangeEnd = rangeStart;
    if (whitespaceLength > 0) {
      if (separatorAndContent.charAt(0) == ' ') rangeStart++;
      else rangeEnd = rangeStart;
      rangeEnd = matcher.start(2) + whitespaceLength;
    }
    return sourceRange(reference.source(), reference.source().start() + rangeStart,
        reference.source().start() + rangeEnd);
  }

  private static SourceAddress sourceRange(SourceAddress source, int start, int end) {
    return new SourceAddress(source.partName(), source.elementPath(), start, end);
  }

  private static boolean hasExactlyOneOrdinarySpace(String value) {
    if (value == null || value.isEmpty() || value.charAt(0) != ' ') return false;
    if (value.length() == 1) return true;
    int next = value.codePointAt(1);
    return !isWhitespace(next);
  }

  private static boolean isWhitespace(int codePoint) {
    return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
        || codePoint == 0x200B || codePoint == 0x200C || codePoint == 0x200D
        || codePoint == 0x2060 || codePoint == 0xFEFF;
  }

  private static String describeSpacing(String value) {
    if (value == null || value.isEmpty()) return "编号后没有空格";
    int firstContent = 0;
    while (firstContent < value.length() && isWhitespace(value.codePointAt(firstContent))) {
      firstContent += Character.charCount(value.codePointAt(firstContent));
    }
    String separator = value.substring(0, firstContent);
    if (separator.isEmpty()) return "编号后没有空格";
    if (separator.codePoints().allMatch(codePoint -> codePoint == ' '))
      return "编号后连续 " + separator.length() + " 个普通半角空格";
    return "编号后空白字符不符合要求";
  }

  private static void checkFields(List<CheckResult> results, ReferenceEntryModel reference) {
    String category = reference.category();
    if (category == null || category.isBlank()) return;
    category = category.toUpperCase(Locale.ROOT);
    var missing = new ArrayList<String>();
    require(missing, "作者", reference.authorText());
    require(missing, "题名", reference.titleText());

    boolean online = category.endsWith("/OL");
    if (online) {
      require(missing, "网络地址", reference.urlText());
      checkAccessDate(missing, reference.accessDateText());
      if (category.startsWith("J/")) {
        require(missing, "期刊来源", reference.sourceText());
        require(missing, "出版年份", reference.yearText());
        require(missing, "页码", reference.pagesText());
      }
    } else if (category.equals("N")) {
      require(missing, "报纸名", reference.sourceText());
      checkNewspaperPublication(missing, reference);
    } else {
      require(missing, category.equals("J") ? "期刊来源（刊名）" : "出版来源", reference.sourceText());
      require(missing, "出版年份", reference.yearText());
      if (category.equals("J")
          || category.equals("M") || category.equals("D")
          || category.equals("C") || category.equals("R"))
        require(missing, "页码", reference.pagesText());
      if (category.equals("M") || category.equals("D")
          || category.equals("C") || category.equals("R")) {
        if (reference.sourceText() != null && !hasPublicationPlaceSourceStructure(reference.sourceText()))
          missing.add("出版地：出版者或授予单位的著录结构");
      } else if (category.equals("J") && reference.yearText() != null
          && !hasJournalIssue(reference)) {
        missing.add("期号（写成年份，卷号(期号)：页码；无卷号可写年份，(期号)：页码）");
      }
    }

    if (!missing.isEmpty())
      results.add(fail("REF-04", "文献类别对应字段和著录结构完整", reference.text() + "；缺少" + String.join("、", missing),
          "REFERENCE_FIELDS_MISSING", reference.source()));
  }

  /** Verifies the two nonempty fields and their separator, not the actual geographic name. */
  private static boolean hasPublicationPlaceSourceStructure(String source) {
    int separator = source.indexOf('：');
    if (separator < 0) separator = source.indexOf(':');
    return separator > 0 && separator < source.length() - 1
        && hasLetterOrDigit(source.substring(0, separator))
        && hasLetterOrDigit(source.substring(separator + 1));
  }

  private static boolean hasLetterOrDigit(String text) {
    return text.codePoints().anyMatch(Character::isLetterOrDigit);
  }

  private static boolean hasJournalIssue(ReferenceEntryModel reference) {
    String publication = publicationStructure(reference);
    if (publication == null) return false;
    Matcher issue = JOURNAL_ISSUE.matcher(publication);
    while (issue.find()) if (issue.group(1).equals(reference.yearText())) return true;
    return false;
  }

  private static void checkAccessDate(List<String> missing, String date) {
    if (date == null || date.isBlank()) {
      missing.add("访问日期");
      return;
    }
    if (!date.matches("\\d{4}-\\d{2}-\\d{2}") || !isValidDate(date))
      missing.add("有效访问日期（当前“" + date + "”无效）");
  }

  private static void checkNewspaperPublication(List<String> missing, ReferenceEntryModel reference) {
    String publication = publicationStructure(reference);
    Matcher date = NEWSPAPER_DATE.matcher(publication == null ? "" : publication);
    if (!date.find()) {
      missing.add("出版日期（YYYY-MM-DD）");
      missing.add("版次（用圆括号标示）");
      return;
    }
    String dateText = date.group();
    if (!isValidDate(dateText.replace('－', '-')))
      missing.add("有效出版日期（当前“" + dateText + "”无效）");
    Matcher edition = NEWSPAPER_EDITION.matcher(publication);
    edition.region(date.end(), publication.length());
    if (!edition.lookingAt()) missing.add("版次（用圆括号标示）");
    else if (edition.group(1).chars().allMatch(character -> character == '0'))
      missing.add("有效版次（当前“" + edition.group(1) + "”无效）");
  }

  private static boolean isValidDate(String value) {
    String[] parts = value.split("-");
    if (parts.length != 3) return false;
    try {
      int year = Integer.parseInt(parts[0]);
      if (year <= 0) return false;
      LocalDate.of(year, Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
      return true;
    } catch (DateTimeException | NumberFormatException error) {
      return false;
    }
  }

  private static String publicationStructure(ReferenceEntryModel reference) {
    if (reference.text() == null) return null;
    Matcher marker = CATEGORY_MARKER.matcher(reference.text());
    while (marker.find()) {
      String category = Normalizer.normalize(marker.group(1), Normalizer.Form.NFKC);
      if (!category.equals(reference.category())) continue;
      return ReferencePublicationText.parse(reference.text().substring(marker.end())).bibliographicText();
    }
    return null;
  }

  private static void checkPageRangeSpacing(List<CheckResult> results, ReferenceEntryModel reference) {
    String pages = reference.pagesText();
    if (pages == null) return;
    Matcher matcher = PAGE_RANGE_SPACING.matcher(pages);
    if (matcher.find()) {
      results.add(fail("REF-04", "页码范围连接号两侧不留空格",
          "页码范围写成“" + pages + "”", "REFERENCE_PAGE_RANGE_SPACING", reference.source()));
    }
  }

  private static void require(List<String> missing, String label, String value) {
    if (value == null || value.isBlank()) missing.add(label);
  }

  private static CheckResult fail(String ruleId, String expected, String actual, String reason, SourceAddress source) {
    return new CheckResult(ruleId, Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        Judgement.FAIL, expected, actual, reason, source);
  }
}
