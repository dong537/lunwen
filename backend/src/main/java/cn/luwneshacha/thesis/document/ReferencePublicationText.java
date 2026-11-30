package cn.luwneshacha.thesis.document;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Separates publication fields from identifiers without changing source text. */
public record ReferencePublicationText(String bibliographicText, String accessDate, String url) {
  private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
  private static final Pattern DOI = Pattern.compile("(?i)\\bdoi[\\s\\p{Zs}]*[:：][\\s\\p{Zs}]*10\\.\\d{4,9}/\\S+");
  private static final Pattern ACCESS_DATE = Pattern.compile("[\\[［](\\d{4}[-－]\\d{1,2}[-－]\\d{1,2})[\\]］]");
  private static final Pattern TRAILING_ACCESS_DATE = Pattern.compile(ACCESS_DATE.pattern() + "[.。．,，;；]*$");

  public static ReferencePublicationText parse(String text) {
    Matcher urls = URL.matcher(text);
    String url = null;
    if (urls.find()) {
      String token = urls.group();
      url = trimUrl(token.substring(0, trailingDateStart(token, false)));
    }
    String fields = urls.replaceAll(match -> " " + match.group().substring(trailingDateStart(match.group(), false)));
    fields = DOI.matcher(fields).replaceAll(match ->
        " " + match.group().substring(trailingDateStart(match.group(), true)));
    Matcher dates = ACCESS_DATE.matcher(fields);
    String accessDate = dates.find() ? dates.group(1) : null;
    return new ReferencePublicationText(dates.replaceAll(" "), accessDate, url);
  }

  private static int trailingDateStart(String token, boolean doi) {
    Matcher date = TRAILING_ACCESS_DATE.matcher(token);
    if (!date.find()) return token.length();
    String prefix = token.substring(0, date.start());
    // Query/fragment dates belong to a URL; a DOI needs an explicit field separator.
    if (doi ? prefix.isEmpty() || ".。．".indexOf(prefix.charAt(prefix.length() - 1)) < 0
        : prefix.indexOf('?') >= 0 || prefix.indexOf('#') >= 0)
      return token.length();
    return date.start();
  }

  private static String trimUrl(String value) {
    String result = value.trim();
    while (!result.isEmpty() && ".。；;:：,，".indexOf(result.charAt(result.length() - 1)) >= 0)
      result = result.substring(0, result.length() - 1);
    if (result.endsWith(")") && count(result, '(') < count(result, ')'))
      result = result.substring(0, result.length() - 1);
    if (result.endsWith("）") && count(result, '（') < count(result, '）'))
      result = result.substring(0, result.length() - 1);
    return result;
  }

  private static int count(String value, char target) {
    int count = 0;
    for (int index = 0; index < value.length(); index++) if (value.charAt(index) == target) count++;
    return count;
  }
}
