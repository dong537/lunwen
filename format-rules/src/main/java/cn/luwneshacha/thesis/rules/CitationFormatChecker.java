package cn.luwneshacha.thesis.rules;

import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared typography check for bracketed numeric citations in thesis and handbook text. */
public final class CitationFormatChecker {
  private static final Pattern CITATION = Pattern.compile("\\[([^\\]]*)\\]");
  private static final Pattern BODY_CITATION = Pattern.compile(
      "\\[\\s*\\d+(?:\\s*[,\\uFF0C\\u3001;\\uFF1B\\-\\u2013\\u2014~\\uFF5E]\\s*\\d+)*\\s*\\]");
  private static final String EXPECTED = "小四号 Times New Roman / 上标";

  public Optional<CheckResult> check(List<RunModel> runs, SourceAddress source) {
    String text = runs.stream().map(RunModel::text).reduce("", String::concat);
    Matcher matcher = CITATION.matcher(text);
    boolean found = false;
    boolean failed = false;
    boolean unknown = false;
    while (matcher.find()) {
      String group = matcher.group(1);
      if (!group.matches("(?s)[\\s\\p{Zs}\\u200B\\u200C\\u200D\\u2060\\uFEFF]*\\d.*")) continue;
      found = true;
      int offset = 0;
      for (RunModel run : runs) {
        int end = offset + run.text().length();
        if (offset < matcher.end() && end > matcher.start()) {
          if (!"superscript".equals(run.verticalAlignment())) failed = true;
          if (run.asciiFont() == null || run.fontSizeHalfPoints() == null) unknown = true;
          else if (!"Times New Roman".equals(run.asciiFont()) || run.fontSizeHalfPoints() != 24) failed = true;
        }
        offset = end;
      }
    }
    if (!found) return Optional.empty();
    if (failed) return Optional.of(result("format mismatch", "CITATION_FORMAT_MISMATCH", Judgement.FAIL, source));
    if (unknown) return Optional.of(result(null, "CITATION_FORMAT_UNKNOWN", Judgement.REVIEW, source));
    return Optional.of(result("matched", "", Judgement.PASS, source));
  }

  /** Excludes valid citation markers from ordinary body typography checks. */
  public List<RunModel> bodyRunsWithoutCitations(List<RunModel> runs) {
    return bodyRunsWithoutCitations(runs, List.of());
  }

  /** Excludes citation markers and additional semantic ranges from ordinary body checks. */
  public List<RunModel> bodyRunsWithoutCitations(List<RunModel> runs, List<int[]> excludedRanges) {
    String text = runs.stream().map(run -> run.text() == null ? "" : run.text()).reduce("", String::concat);
    Matcher matcher = BODY_CITATION.matcher(text);
    List<int[]> ranges = new java.util.ArrayList<>();
    while (matcher.find()) ranges.add(new int[] {matcher.start(), matcher.end()});
    ranges.addAll(excludedRanges);
    ranges.sort(java.util.Comparator.comparingInt(range -> range[0]));
    if (ranges.isEmpty()) return runs;

    List<RunModel> bodyRuns = new java.util.ArrayList<>();
    int runStart = 0;
    for (RunModel run : runs) {
      String runText = run.text() == null ? "" : run.text();
      int runEnd = runStart + runText.length();
      int cursor = runStart;
      for (int[] range : ranges) {
        if (range[1] <= runStart) continue;
        if (range[0] >= runEnd) break;
        int bodyEnd = Math.min(range[0], runEnd);
        if (cursor < bodyEnd) bodyRuns.add(slice(run, cursor - runStart, bodyEnd - runStart));
        cursor = Math.max(cursor, Math.min(range[1], runEnd));
      }
      if (cursor < runEnd) bodyRuns.add(slice(run, cursor - runStart, runText.length()));
      runStart = runEnd;
    }
    return List.copyOf(bodyRuns);
  }

  private static RunModel slice(RunModel run, int start, int end) {
    SourceAddress source = run.source();
    SourceAddress sliceSource = source == null ? null : new SourceAddress(source.partName(),
        source.elementPath(), source.start() + start, source.start() + end);
    return new RunModel(run.text().substring(start, end), run.asciiFont(), run.highAnsiFont(),
        run.eastAsiaFont(), run.complexFont(), run.fontSizeHalfPoints(),
        run.complexFontSizeHalfPoints(), run.bold(), run.verticalAlignment(), sliceSource);
  }

  private static CheckResult result(String actual, String reason, Judgement judgement, SourceAddress source) {
    return new CheckResult("CITE-01", Applicability.APPLICABLE, ExecutionStatus.EXECUTED,
        judgement, EXPECTED, actual, reason, source);
  }
}
