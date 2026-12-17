package cn.luwneshacha.thesis.document;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ReferenceEntryParser {
  private static final Pattern HEADING = Pattern.compile("^(?:参\\s*考\\s*文\\s*献|references)\\s*$", Pattern.CASE_INSENSITIVE);
  private static final Pattern END_HEADING = Pattern.compile(
      "^(?:致[\\s\\p{Zs}]*谢|Acknowledg(?:e)?ments?|附[\\s\\p{Zs}]*录(?:[\\s\\p{Zs}]*[A-Z](?:[\\s\\p{Zs}]+\\S.*|\\p{IsHan}.*)?|[\\s\\p{Zs}]+\\S.*)?|Appendix(?:[\\s\\p{Zs}]+[A-Z])?(?:[\\s\\p{Zs}]+\\S.*)?)[\\s\\p{Zs}]*$",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern NUMBER = Pattern.compile("^\\s*[\\[［](\\d+)[\\]］]");
  private static final Pattern ENTRY_BREAK = Pattern.compile(
      "[\\r\\n][\\t\\p{Zs}]*(?=[\\[［]\\d+[\\]］])");
  private static final String TYPE_CODE =
      "(?:[EＥ][BＢ]|[DＤ][BＢ]|[CＣ][PＰ]|[MＭJＪDＤCＣNＮRＲSＳPＰZＺAＡ])";
  private static final String CARRIER_CODE =
      "(?:[/／](?:[OＯ][LＬ]|[CＣ][DＤ]|[DＤ][KＫ]|[MＭ][TＴ]))?";
  private static final Pattern BIBLIOGRAPHIC_CATEGORY = Pattern.compile(
      "[\\[［]" + TYPE_CODE + CARRIER_CODE + "[\\]］](?=[\\s\\p{Zs}]*(?:[.。．]|//|$))",
      Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  /** GB/T 7714 常见文献类型：单字母类型，以及电子资源、数据库和计算机程序。 */
  private static final Pattern CATEGORY = Pattern.compile(
      "[\\[［](" + TYPE_CODE + CARRIER_CODE + ")[\\]］](?=[\\s\\p{Zs}]*(?:[.。．]|//|$))");
  private static final Pattern YEAR = Pattern.compile("(?<!\\d)((?:19|20)\\d{2})(?!\\d)");
  private static final Pattern NEWSPAPER_PAGE = Pattern.compile(
      "(?<!\\d)(?:19|20)\\d{2}[-－]\\d{1,2}[-－]\\d{1,2}\\s*[（(](\\d{1,3})[）)]");
  /**
   * GB/T 7714 entries usually introduce pages with a colon, but online-first
   * journal records also use a comma before a page range, e.g. "Journal, 1-10"
   * followed by the access date. Supplementary pages may be joined with "+",
   * e.g. "83-85+89". Only the comma form with an actual range is accepted so a
   * publication year such as ", 2024." cannot become a page.
   */
  private static final String PAGE_ATOM = "\\d+(?:[-－][\\s\\p{Zs}]*\\d+)?";
  private static final String PAGE_SEQUENCE = PAGE_ATOM + "(?:[+＋]" + PAGE_ATOM + ")*";
  private static final Pattern PAPER_YEAR = Pattern.compile(
      "(?:^|[\\s\\p{Zs}.。．,，:：])[\\s\\p{Zs}]*((?:19|20)\\d{2})(?=[\\s\\p{Zs}]*(?:[:：.。．,，;；]|$))");
  private static final Pattern PAGES = Pattern.compile(
      "(?:(?:[:：])\\s*(" + PAGE_SEQUENCE + ")|(?:[,，])\\s*(\\d+[-－][\\s\\p{Zs}]*\\d+(?:[+＋]\\d+(?:[-－][\\s\\p{Zs}]*\\d+)?)*))"
          + "(?=\\s*(?:[.。．,，;；)\\]］\\[［]|$))");
  private static final Pattern PAPER_PAGES = Pattern.compile("[\\s\\p{Zs}]*" + PAGES.pattern());
  private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");

  public ReferenceParseResult parseDocument(List<ReferenceTextEvidence> paragraphs) {
    var selected = new ArrayList<ReferenceTextEvidence>();
    boolean inReferences = false;
    for (ReferenceTextEvidence paragraph : paragraphs) {
      String rawText = paragraph.text();
      String text = rawText.trim();
      if (isReferenceHeading(text)) { inReferences = true; continue; }
      if (inReferences && END_HEADING.matcher(removeInvisibleFormatting(text)).matches()) {
        inReferences = false; continue;
      }
      if (inReferences && !isFormattingBlank(text)) selected.add(paragraph);
    }
    return parseEntries(selected);
  }

  /** Parses only paragraphs already selected as bibliography content by the caller. */
  public ReferenceParseResult parseEntries(List<ReferenceTextEvidence> paragraphs) {
    var result = new ArrayList<ReferenceEntryModel>();
    var unparsed = new ArrayList<UnparsedReference>();
    for (ReferenceTextEvidence paragraph : paragraphs) {
      String rawText = paragraph.text();
      String text = rawText.trim();
      if (isFormattingBlank(text)) continue;
      var entryStarts = new ArrayList<Integer>();
      entryStarts.add(0);
      Matcher entryBreak = ENTRY_BREAK.matcher(rawText);
      while (entryBreak.find()) entryStarts.add(entryBreak.end());
      for (int i = 0; i < entryStarts.size(); i++) {
        int start = entryStarts.get(i);
        int end = i + 1 < entryStarts.size() ? entryStarts.get(i + 1) : rawText.length();
        String entryRawText = rawText.substring(start, end);
        if (!parseEntry(result, paragraph, entryRawText, start)) {
          String entryText = entryRawText.trim();
          if (!isFormattingBlank(entryText))
            unparsed.add(new UnparsedReference(entryText,
                trimmedTextSource(paragraph.source(), entryRawText, entryText, start),
                "REFERENCE_ENTRY_UNRECOGNIZED"));
        }
      }
    }
    return new ReferenceParseResult(result, unparsed);
  }

  private static boolean parseEntry(List<ReferenceEntryModel> result, ReferenceTextEvidence paragraph,
      String rawText, int entryStart) {
    String text = rawText.trim();
    if (isFormattingBlank(text)) return true;
    Matcher number = NUMBER.matcher(text);
    String numberValue = null;
    int numberEnd = 0;
    boolean numbered = number.find();
    boolean generatedNumber = false;
    if (numbered) {
      numberValue = number.group(1);
      numberEnd = number.end();
    } else {
      numberValue = entryStart == 0 ? automaticNumber(paragraph) : null;
      numbered = numberValue != null;
      generatedNumber = numbered;
    }
    // Some Word documents contain a real bibliography but omit the required
    // numeric labels. Count those entries so REF-05 reports the true count;
    // the missing label is reported separately by REF-07.
    if (!numbered && !isUnnumberedBibliographyEntry(text)) return false;
    Matcher category = uniqueCategoryAfterContent(text, numberEnd, CATEGORY);
    boolean hasCategory = category.find();
    var fields = extractFields(text, numberEnd, category, hasCategory);
    SourceAddress textSource = trimmedTextSource(paragraph.source(), rawText, text, entryStart);
    result.add(new ReferenceEntryModel(textSource, numbered ? numberValue : null, text,
        hasCategory ? normalizedCategory(category) : null, !hasCategory || paragraph.uncertain(),
        fields.author(), fields.title(), fields.source(), fields.year(), fields.pages(),
        fields.accessDate(), fields.url(), paragraph.numberingSeparatorSpaces(),
        paragraph.numberingFormatTrailingSpaces(),
        entryStart == 0 && paragraph.automaticNumbering() && generatedNumber,
        paragraph.numberingSuffix(), paragraph.uncertain()));
    return true;
  }

  private static SourceAddress trimmedTextSource(SourceAddress paragraphSource, String rawText,
      String trimmedText, int entryStart) {
    int leadingCharacters = 0;
    while (leadingCharacters < rawText.length() && rawText.charAt(leadingCharacters) <= ' ')
      leadingCharacters++;
    int start = paragraphSource.start() + entryStart + leadingCharacters;
    return new SourceAddress(paragraphSource.partName(), paragraphSource.elementPath(), start,
        start + trimmedText.length());
  }

  /**
   * Word automatic numbering is rendered outside the paragraph text. The parser
   * stores the rendered label separately, so only an unambiguous numeric label
   * is accepted as a reference number. Labels such as "1." and "1、" are
   * normalized; chapter labels or unresolved numbering are deliberately left
   * unresolved and remain subject to the missing-number rule.
   */
  private static String automaticNumber(ReferenceTextEvidence paragraph) {
    if (!paragraph.automaticNumbering() || paragraph.numberingLabel() == null) return null;
    Matcher label = Pattern.compile("^\\s*(?:\\[)?([1-9][0-9]*)(?:\\])?[.、．)]?\\s*$")
        .matcher(paragraph.numberingLabel());
    return label.matches() ? label.group(1) : null;
  }

  private static boolean isReferenceHeading(String text) {
    if (text == null) return false;
    String compact = compactFormattingWhitespace(text);
    return HEADING.matcher(compact).matches();
  }

  private static String compactFormattingWhitespace(String text) {
    return text.codePoints()
        .filter(codePoint -> !Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)
            && !isInvisibleFormattingWhitespace(codePoint))
        .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
        .toString();
  }

  private static String removeInvisibleFormatting(String text) {
    return text.codePoints()
        .filter(codePoint -> !isInvisibleFormattingWhitespace(codePoint))
        .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
        .toString();
  }

  private static boolean isInvisibleFormattingWhitespace(int codePoint) {
    return codePoint == 0x200B || codePoint == 0x200C || codePoint == 0x200D
        || codePoint == 0x2060 || codePoint == 0xFEFF;
  }

  private static boolean isUnnumberedBibliographyEntry(String text) {
    Matcher category = uniqueCategoryAfterContent(text, 0, BIBLIOGRAPHIC_CATEGORY);
    boolean hasCategory = category.find();
    String authorAndTitle = hasCategory ? text.substring(0, category.start()).trim() : text.trim();
    int separator = firstTitleSeparator(authorAndTitle);
    if (separator <= 0 || separator >= authorAndTitle.length() - 1) return false;
    if (hasCategory) return true;

    String titleAndPublication = text.substring(separator + 1).trim();
    int titleEnd = firstTitleSeparator(titleAndPublication);
    if (titleEnd <= 0 || titleEnd >= titleAndPublication.length() - 1) return false;
    String publicationDetails = trimPunctuation(titleAndPublication.substring(titleEnd + 1));
    Matcher year = YEAR.matcher(publicationDetails);
    return URL.matcher(publicationDetails).find()
        || year.find() && !isFormattingBlank(publicationDetails.substring(0, year.start()));
  }

  private static Matcher uniqueCategoryAfterContent(String text, int bodyStart, Pattern pattern) {
    Matcher candidates = pattern.matcher(text);
    candidates.region(bodyStart, text.length());
    if (!candidates.find()) return pattern.matcher("");
    int categoryStart = candidates.start();
    if (candidates.find()) return pattern.matcher("");
    if (isFormattingBlank(text.substring(bodyStart, categoryStart))) return pattern.matcher("");

    Matcher result = pattern.matcher(text);
    result.region(categoryStart, text.length());
    return result;
  }

  private static Fields extractFields(String text, int numberEnd, Matcher category, boolean hasCategory) {
    if (!hasCategory) return new Fields(null, null, null, null, null, null, null);
    String body = text.substring(Math.min(numberEnd, text.length())).trim();
    int categoryStart = category.start();
    int bodyOffset = text.length() - body.length();
    int relativeCategoryStart = Math.max(0, categoryStart - bodyOffset);
    if (relativeCategoryStart > body.length()) return new Fields(null, null, null, null, null, null, null);
    String authorAndTitle = body.substring(0, relativeCategoryStart).trim();
    String author = null;
    String title = null;
    int separator = firstTitleSeparator(authorAndTitle);
    if (separator >= 0) {
      author = trimPunctuation(authorAndTitle.substring(0, separator));
      title = trimPunctuation(authorAndTitle.substring(separator + 1));
    }
    String publication = trimPunctuation(body.substring(Math.min(body.length(), relativeCategoryStart +
        (category.end() - category.start()))));
    var publicationText = ReferencePublicationText.parse(publication);
    String url = publicationText.url();
    String accessDate = publicationText.accessDate();
    String bibliographicDetails = trimPunctuation(publicationText.bibliographicText());

    String categoryValue = normalizedCategory(category);
    boolean paperPublication = List.of("M", "C", "D", "R").contains(categoryValue.toUpperCase(Locale.ROOT));
    Matcher yearMatcher = (paperPublication ? PAPER_YEAR : YEAR).matcher(bibliographicDetails);
    String year = yearMatcher.find() ? yearMatcher.group(1) : null;
    String source = year == null ? trimPunctuation(bibliographicDetails)
        : trimPunctuation(bibliographicDetails.substring(0, yearMatcher.start(1)));
    String pages = null;
    if (paperPublication) {
      if (year != null) {
        Matcher pagesMatcher = PAPER_PAGES.matcher(bibliographicDetails);
        pagesMatcher.region(yearMatcher.end(1), bibliographicDetails.length());
        if (pagesMatcher.lookingAt()) {
          String pageValue = pagesMatcher.group(1) != null ? pagesMatcher.group(1) : pagesMatcher.group(2);
          pages = pageValue.replace('－', '-').replace('＋', '+');
        }
      }
    } else if (categoryValue.equals("N")) {
      Matcher newspaperPageMatcher = NEWSPAPER_PAGE.matcher(bibliographicDetails);
      if (newspaperPageMatcher.find()) pages = newspaperPageMatcher.group(1);
    } else {
      Matcher pagesMatcher = PAGES.matcher(bibliographicDetails);
      while (pagesMatcher.find()) {
        String pageValue = pagesMatcher.group(1) != null ? pagesMatcher.group(1) : pagesMatcher.group(2);
        pages = pageValue.replace('－', '-').replace('＋', '+');
      }
    }
    if (categoryValue.equalsIgnoreCase("J/OL")) {
      source = emptyToNull(source);
    } else if (isElectronic(categoryValue)) {
      source = url == null ? source : url;
    }
    return new Fields(emptyToNull(author), emptyToNull(title), emptyToNull(source), year, pages,
        accessDate, url);
  }

  private static String normalizedCategory(Matcher category) {
    return Normalizer.normalize(category.group(1), Normalizer.Form.NFKC);
  }

  private static int firstTitleSeparator(String value) {
    int ascii = value.indexOf('.');
    int full = value.indexOf('。');
    int fullWidth = value.indexOf('．');
    if (ascii < 0) return full < 0 ? fullWidth : fullWidth < 0 ? full : Math.min(full, fullWidth);
    if (full < 0) return fullWidth < 0 ? ascii : Math.min(ascii, fullWidth);
    return fullWidth < 0 ? Math.min(ascii, full) : Math.min(Math.min(ascii, full), fullWidth);
  }

  private static String trimPunctuation(String value) {
    return value.replaceFirst("^[\\s\\p{Zs}.。．；;:：]+", "")
        .replaceFirst("[\\s\\p{Zs}.。．；;:：,，]+$", "").trim();
  }

  private static String emptyToNull(String value) { return value == null || isFormattingBlank(value) ? null : value; }

  private static boolean isFormattingBlank(String value) {
    return value != null && value.codePoints().allMatch(codePoint ->
        Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
            || isInvisibleFormattingWhitespace(codePoint));
  }

  private static boolean isElectronic(String category) {
    String normalized = category.toUpperCase(Locale.ROOT);
    return normalized.contains("/OL") || normalized.equals("EB") || normalized.equals("DB")
        || normalized.equals("CP");
  }

  private record Fields(String author, String title, String source, String year, String pages,
      String accessDate, String url) {}
}
