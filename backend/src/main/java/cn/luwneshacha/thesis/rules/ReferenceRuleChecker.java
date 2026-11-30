package cn.luwneshacha.thesis.rules;

import cn.luwneshacha.thesis.document.ReferenceEntryModel;
import cn.luwneshacha.thesis.document.ReferencePublicationText;
import cn.luwneshacha.thesis.document.ParsedDocument;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ReferenceRuleChecker implements RuleModule {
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

  @Override
  public List<CheckResult> check(ParsedDocument document, RuleSet rules) {
    return check(document.references());
  }

  @Override
  public Evaluation evaluate(ParsedDocument document, RuleSet rules) {
    var references = document.references();
    var findings = check(references);
    if (references.isEmpty()) return new Evaluation(findings, List.of());
    int unknownFields = (int) references.stream()
        .filter(reference -> reference.category() == null || reference.category().isBlank()
            || reference.needsReview())
        .count();
    int unknownNumbers = (int) references.stream()
        .filter(reference -> reference.needsReview() || matchedTextualNumber(reference) == null)
        .count();
    String moduleId = getClass().getSimpleName();
    return new Evaluation(findings, List.of(
        new RuleRun("REF-04", moduleId, references.size(), references.size() - unknownFields,
            unknownFields, null),
        new RuleRun("REF-07", moduleId, references.size(), references.size() - unknownNumbers,
            unknownNumbers, null)));
  }

  List<CheckResult> check(List<ReferenceEntryModel> references) {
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
    // Only a literal [n] in the original text has a separator to inspect. Generated
    // labels remain available for sequence checks and the document-wide numbering policy.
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
