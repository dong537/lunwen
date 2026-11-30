package cn.luwneshacha.thesis.rendering;

import static cn.luwneshacha.thesis.rendering.RenderedLayoutEvidence.normalized;

import cn.luwneshacha.thesis.rendering.RenderedLayoutEvidence.TableContinuationPage;
import cn.luwneshacha.thesis.rendering.RenderedLayoutEvidence.TablePaginationDecision;
import cn.luwneshacha.thesis.rendering.RenderedLayoutEvidence.TablePaginationStatus;
import cn.luwneshacha.thesis.rendering.RenderedLayoutEvidence.TextLine;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** Complete, unique row mapping for plain inline tables; never guesses from header similarity. */
final class TablePaginationMapper {
  private static final double MAX_WRAPPED_LINE_GAP_POINTS = 36;

  private TablePaginationMapper() {}

  static TablePaginationDecision map(RenderedLayoutEvidence evidence, String caption,
      List<String> headers, List<List<String>> rows, String continuationCaption) {
    if (!"available".equals(evidence.provenance().status()) || headers.isEmpty() || rows.isEmpty()
        || normalized(caption).isEmpty() || normalized(continuationCaption).isEmpty())
      return unknown("TABLE_RENDER_INPUT_INCOMPLETE");
    List<String> rowTargets = rows.stream().map(row -> normalized(String.join("", row))).toList();
    if (rowTargets.stream().anyMatch(String::isEmpty)
        || new HashSet<>(rowTargets).size() != rowTargets.size())
      return unknown("TABLE_RENDER_ROWS_NOT_UNIQUE");
    List<TextLine> lines = evidence.lines().stream()
        .filter(line -> !normalized(line.text()).isEmpty())
        .sorted(Comparator.comparingInt(TextLine::page).thenComparingDouble(TextLine::y)).toList();
    // Even a label with unusable geometry prevents an assertion that it is absent.
    if (lines.stream().anyMatch(line -> !validLine(evidence, line)))
      return unknown("TABLE_RENDER_GEOMETRY_INVALID");
    List<Span> captions = matches(lines, normalized(caption));
    if (captions.size() != 1) return unknown("TABLE_RENDER_CAPTION_NOT_UNIQUE");
    Span captionSpan = captions.getFirst();
    String headerTarget = normalized(String.join("", headers));
    if (headerTarget.isEmpty()) return unknown("TABLE_RENDER_HEADER_EMPTY");
    List<Span> headerMatches = matches(lines, headerTarget);
    List<Span> initialHeaders = headerMatches.stream().filter(span ->
        span.start() == captionSpan.end() + 1
            && lines.get(span.start()).page() == lines.get(captionSpan.end()).page()).toList();
    if (initialHeaders.size() != 1) return unknown("TABLE_RENDER_HEADER_NOT_BOUND_TO_CAPTION");
    Span header = initialHeaders.getFirst();
    var data = new ArrayList<Span>();
    Span previous = header;
    for (String target : rowTargets) {
      List<Span> found = matches(lines, target);
      if (found.size() != 1) return unknown("TABLE_RENDER_ROW_NOT_UNIQUE");
      Span row = found.getFirst();
      int previousPage = lines.get(previous.end()).page();
      int rowPage = lines.get(row.start()).page();
      if (row.start() <= previous.end() || rowPage > previousPage + 1
          || (rowPage == previousPage && row.start() != previous.end() + 1))
        return unknown("TABLE_RENDER_ROW_ORDER_UNCONFIRMED");
      data.add(row);
      previous = row;
    }
    int firstPage = lines.get(header.start()).page();
    int lastPage = lines.get(data.getLast().end()).page();
    if (firstPage == lastPage)
      return new TablePaginationDecision(TablePaginationStatus.SINGLE_PAGE, List.of(), null);
    String label = normalized(continuationCaption);
    var continuationPages = new ArrayList<TableContinuationPage>();
    for (int page = firstPage + 1; page <= lastPage; page++) {
      int rowIndex = -1;
      for (int index = 0; index < data.size(); index++) {
        if (lines.get(data.get(index).start()).page() == page) {
          rowIndex = index;
          break;
        }
      }
      if (rowIndex < 0) return unknown("TABLE_RENDER_PAGE_GAP");
      Span firstRow = data.get(rowIndex);
      int continuationPage = page;
      List<Span> precedingHeaders = headerMatches.stream().filter(span ->
          lines.get(span.start()).page() == continuationPage && span.end() < firstRow.start())
          .toList();
      Span attachedHeader = precedingHeaders.stream().filter(span ->
          span.end() == firstRow.start() - 1).findFirst().orElse(null);
      // Matching words elsewhere on this page cannot prove this table's continuation.
      if (!precedingHeaders.isEmpty() && attachedHeader == null)
        return unknown("TABLE_RENDER_CONTINUATION_BOUNDARY_AMBIGUOUS");
      int boundary = attachedHeader == null ? firstRow.start() : attachedHeader.start();
      boolean hasLabel = false;
      boolean hasDetachedLabel = false;
      for (int index = 0; index < firstRow.start(); index++) {
        TextLine line = lines.get(index);
        if (line.page() == page && label.equals(normalized(line.text()))) {
          if (index == boundary - 1) hasLabel = true;
          else hasDetachedLabel = true;
        }
      }
      if (hasDetachedLabel && !hasLabel)
        return unknown("TABLE_RENDER_CONTINUATION_BOUNDARY_AMBIGUOUS");
      boolean hasHeader = attachedHeader != null;
      continuationPages.add(new TableContinuationPage(page, rowIndex, hasLabel, hasHeader));
    }
    return new TablePaginationDecision(TablePaginationStatus.MULTI_PAGE, continuationPages, null);
  }

  private static List<Span> matches(List<TextLine> lines, String target) {
    var found = new ArrayList<Span>();
    for (int start = 0; start < lines.size(); start++) {
      StringBuilder candidate = new StringBuilder();
      for (int end = start; end < lines.size(); end++) {
        TextLine line = lines.get(end);
        if (line.page() != lines.get(start).page() || (end > start
            && line.y() - lines.get(end - 1).y() > MAX_WRAPPED_LINE_GAP_POINTS)) break;
        candidate.append(normalized(line.text()));
        if (!target.startsWith(candidate.toString())) break;
        if (target.contentEquals(candidate)) {
          found.add(new Span(start, end));
          break;
        }
      }
    }
    return found;
  }

  private static boolean validLine(RenderedLayoutEvidence evidence, TextLine line) {
    if (line.page() < 1 || line.page() > evidence.provenance().pageCount()
        || !Double.isFinite(line.y()) || line.y() < 0) return false;
    return line.glyphs().stream().allMatch(glyph -> Double.isFinite(glyph.x())
        && glyph.x() >= 0 && Double.isFinite(glyph.width()) && glyph.width() >= 0);
  }

  private static TablePaginationDecision unknown(String reason) {
    return new TablePaginationDecision(TablePaginationStatus.UNKNOWN, List.of(), reason);
  }

  private record Span(int start, int end) {}
}
