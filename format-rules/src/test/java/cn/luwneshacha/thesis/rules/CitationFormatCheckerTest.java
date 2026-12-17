package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class CitationFormatCheckerTest {
  private static final SourceAddress SOURCE = new SourceAddress("word/document.xml", List.of(0), 0, 4);
  private final CitationFormatChecker checker = new CitationFormatChecker();

  @Test void wrongAsciiFontOnSuperscriptCitationFailsWithCitationRule() {
    var result = checker.check(List.of(run("[10]", "宋体", "superscript")), SOURCE).orElseThrow();

    assertEquals("CITE-01", result.ruleId());
    assertEquals(Judgement.FAIL, result.judgement());
    assertEquals("CITATION_FORMAT_MISMATCH", result.reasonCode());
  }

  @Test void correctTimesNewRomanSmallFourSuperscriptPasses() {
    var result = checker.check(List.of(run("[10]", "Times New Roman", "superscript")), SOURCE).orElseThrow();

    assertEquals(Judgement.PASS, result.judgement());
  }

  @Test void missingFontEvidenceIsReviewOnlyWhenNoKnownMismatchExists() {
    var result = checker.check(List.of(run("[10]", null, "superscript")), SOURCE).orElseThrow();

    assertEquals(Judgement.REVIEW, result.judgement());
    assertEquals("CITATION_FORMAT_UNKNOWN", result.reasonCode());
  }

  @Test void citationFormattingCanSpanMultipleRuns() {
    var result = checker.check(List.of(run("[", "Times New Roman", "superscript"),
        run("10", "宋体", "superscript"), run("]", "Times New Roman", "superscript")), SOURCE).orElseThrow();

    assertEquals(Judgement.FAIL, result.judgement());
  }

  @Test void ordinaryBodyChecksExcludeCitationTextAndKeepSourceOffsets() {
    var ordinary = run("body [10] tail", "Times New Roman", null);
    var bodyRuns = checker.bodyRunsWithoutCitations(List.of(ordinary));

    assertEquals("body  tail", bodyRuns.stream().map(RunModel::text).reduce("", String::concat));
    assertEquals(2, bodyRuns.size());
    assertEquals(0, bodyRuns.get(0).source().start());
    assertEquals(5, bodyRuns.get(0).source().end());
    assertEquals(9, bodyRuns.get(1).source().start());
    assertEquals(14, bodyRuns.get(1).source().end());
    assertTrue(checker.check(bodyRuns, SOURCE).isEmpty());
  }

  private static RunModel run(String text, String ascii, String verticalAlignment) {
    SourceAddress source = new SourceAddress("word/document.xml", List.of(0), 0, text.length());
    return new RunModel(text, ascii, ascii, "宋体", null, 24, null, false,
        verticalAlignment, source);
  }
}
