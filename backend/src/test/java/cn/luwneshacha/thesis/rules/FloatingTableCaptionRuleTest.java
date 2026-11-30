package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.document.ParsedDocument;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import cn.luwneshacha.thesis.document.TableModel;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FloatingTableCaptionRuleTest {
  @Test
  void floatingAndUnknownFlowsCannotProveCaptionPositionFromXmlOrder() {
    for (var flow : List.of(TableModel.FlowPosition.FLOATING, TableModel.FlowPosition.UNKNOWN)) {
      for (boolean captionBefore : List.of(false, true)) {
        var caption = paragraph("表1-1 测试结果", 2, "宋体", 21);
        var table = table(1, caption, captionBefore, false, flow, false);
        var evaluated = evaluate(List.of(table), List.of(caption));

        assertFalse(evaluated.results().stream().anyMatch(result ->
            result.reasonCode().equals("TABLE_CAPTION_BELOW")), flow + ": " + captionBefore);
        assertTrue(evaluated.results().stream().anyMatch(result ->
            result.reasonCode().equals("TABLE_LAYOUT_REVIEW")
                && result.judgement() == Judgement.REVIEW), evaluated.results().toString());
        assertEquals(new RuleRun("TAB-03", "TableRuleModule", 1, 0, 1, null),
            run(evaluated, "TAB-03"));
      }
    }
  }

  @Test
  void anInTableCaptionRetainsKnownOrderWhenTheWholeTableFloats() {
    String text = "表1-1 表内题名";
    var caption = paragraph(text, new SourceAddress("word/document.xml",
        List.of(0, 1, 0, 0, 0), 0, text.length()), "宋体", 21);
    for (var flow : List.of(TableModel.FlowPosition.FLOATING, TableModel.FlowPosition.UNKNOWN)) {
      var evaluated = evaluate(List.of(table(1, caption, true, false, flow, true)), List.of(caption));

      assertFalse(evaluated.results().stream().anyMatch(result ->
          result.reasonCode().equals("TABLE_LAYOUT_REVIEW")
              || result.reasonCode().equals("TABLE_CAPTION_BELOW")), evaluated.results().toString());
      assertEquals(new RuleRun("TAB-03", "TableRuleModule", 1, 1, 0, null),
          run(evaluated, "TAB-03"));
    }
  }

  @Test
  void uncertainPositionDoesNotSkipCaptionTypographyBordersOrReference() {
    var caption = paragraph("表1-1 测试结果", 2, "黑体", 28);
    var table = table(1, caption, false, false, TableModel.FlowPosition.FLOATING, false);
    var evaluated = evaluate(List.of(table), List.of(caption));

    for (String rule : List.of("CAPTION-FONT", "CAPTION-SIZE", "TAB-01", "TAB-02")) {
      assertTrue(evaluated.results().stream().anyMatch(result ->
          result.ruleId().equals(rule) && result.judgement() == Judgement.FAIL),
          rule + ": " + evaluated.results());
      assertEquals(new RuleRun(rule, "TableRuleModule", 1, 1, 0, null), run(evaluated, rule));
    }
    assertEquals(new RuleRun("TAB-03", "TableRuleModule", 1, 0, 1, null),
        run(evaluated, "TAB-03"));
  }

  @Test
  void unresolvedCaptionOwnershipIsReviewRatherThanMissingCaption() {
    var table = table(1, null, false, true, TableModel.FlowPosition.INLINE_BODY, true);
    var evaluated = evaluate(List.of(table), List.of());

    assertFalse(evaluated.results().stream().anyMatch(result ->
        result.reasonCode().equals("TABLE_CAPTION_MISSING")), evaluated.results().toString());
    assertTrue(evaluated.results().stream().anyMatch(result ->
        result.reasonCode().equals("TABLE_LAYOUT_REVIEW")
            && result.judgement() == Judgement.REVIEW), evaluated.results().toString());
    assertEquals(new RuleRun("TAB-03", "TableRuleModule", 1, 0, 1, null),
        run(evaluated, "TAB-03"));
  }

  @Test
  void ordinaryInlineTableWithFollowingCaptionStillFailsPosition() {
    var caption = paragraph("表1-1 测试结果", 2, "宋体", 21);
    var table = table(1, caption, false, false, TableModel.FlowPosition.INLINE_BODY, true);
    var evaluated = evaluate(List.of(table), List.of(caption));

    assertTrue(evaluated.results().stream().anyMatch(result ->
        result.reasonCode().equals("TABLE_CAPTION_BELOW")
            && result.judgement() == Judgement.FAIL), evaluated.results().toString());
    assertEquals(new RuleRun("TAB-03", "TableRuleModule", 1, 1, 0, null),
        run(evaluated, "TAB-03"));
  }

  @Test
  void unambiguousMissingCaptionStillFailsIndependentlyOfFlow() {
    for (var flow : TableModel.FlowPosition.values()) {
      var table = table(1, null, false, false, flow, true);
      assertTrue(evaluate(List.of(table), List.of()).results().stream().anyMatch(result ->
          result.reasonCode().equals("TABLE_CAPTION_MISSING")
              && result.judgement() == Judgement.FAIL), flow.toString());
    }
  }

  @Test
  void sequenceUsesNumericMeaningWhileSpacingAndFullwidthFormattingStillFail() {
    var captions = List.of("表 1-1 第一项", "表1 - 2 第二项", "表\u00a01-3 第三项",
        "表１－４ 第四项", "表1-5 第五项");
    var evaluated = sequence(captions);

    assertFalse(evaluated.results().stream().anyMatch(result ->
        result.reasonCode().equals("TABLE_NUMBER_SEQUENCE_MISMATCH")),
        evaluated.results().toString());
    assertEquals(new RuleRun("TAB-05", "TableRuleModule", 5, 5, 0, null),
        run(evaluated, "TAB-05"));
    assertEquals(4, evaluated.results().stream().filter(result ->
        result.reasonCode().equals("TABLE_CAPTION_NUMBER_FORMAT")
            && result.judgement() == Judgement.FAIL).count());
  }

  @Test
  void normalizedNumbersDoNotHideRealDuplicatesGapsOrReversedOrder() {
    for (var captions : List.of(
        List.of("表 1-1 第一项", "表1-1 第二项"),
        List.of("表１－１ 第一项", "表1-3 第二项"),
        List.of("表1-2 第一项", "表 1-1 第二项"))) {
      var evaluated = sequence(captions);
      assertTrue(evaluated.results().stream().anyMatch(result ->
          result.reasonCode().equals("TABLE_NUMBER_SEQUENCE_MISMATCH")
              && result.judgement() == Judgement.FAIL), captions + ": " + evaluated.results());
    }
  }

  @Test
  void malformedExtraNumberSuffixIsNotAcceptedAsAKnownSequence() {
    var evaluated = sequence(List.of("表1-1-2 错误编号"));

    assertEquals(new RuleRun("TAB-05", "TableRuleModule", 1, 0, 1, null),
        run(evaluated, "TAB-05"));
    assertTrue(evaluated.results().stream().anyMatch(result ->
        result.reasonCode().equals("TABLE_CAPTION_NUMBER_FORMAT")));
  }

  @Test
  void unresolvedCaptionOnlyMakesTheRemainingChapterSequenceUnknown() {
    var first = paragraph("表1-1 第一项", 1, "宋体", 21);
    var later = paragraph("表1-3 第三项", 5, "宋体", 21);
    var nextChapter = paragraph("第二章  结果", 8, "黑体", 32);
    var nextCaption = paragraph("表2-2 第二章错误起号", 9, "宋体", 21);
    var evaluated = evaluate(List.of(
        table(2, first, true, false, TableModel.FlowPosition.INLINE_BODY, true),
        table(4, null, false, true, TableModel.FlowPosition.INLINE_BODY, true),
        table(6, later, true, false, TableModel.FlowPosition.INLINE_BODY, true),
        table(10, nextCaption, true, false, TableModel.FlowPosition.INLINE_BODY, true)),
        List.of(first, later, nextChapter, nextCaption));

    var failures = evaluated.results().stream().filter(result ->
        result.reasonCode().equals("TABLE_NUMBER_SEQUENCE_MISMATCH")).toList();
    assertEquals(1, failures.size(), failures.toString());
    assertEquals(nextCaption.source(), failures.getFirst().source());
    assertEquals("2-1", failures.getFirst().expected());
    assertEquals(new RuleRun("TAB-05", "TableRuleModule", 4, 2, 2, null),
        run(evaluated, "TAB-05"));
  }

  @Test
  void anUnknownSequenceRangeDoesNotHideAnIndependentDuplicate() {
    var first = paragraph("表1-1 第一项", 1, "宋体", 21);
    var duplicate = paragraph("表1-1 独立重复编号", 5, "宋体", 21);
    var evaluated = evaluate(List.of(
        table(2, first, true, false, TableModel.FlowPosition.INLINE_BODY, true),
        table(4, null, false, true, TableModel.FlowPosition.INLINE_BODY, true),
        table(6, duplicate, true, false, TableModel.FlowPosition.INLINE_BODY, true)),
        List.of(first, duplicate));

    assertTrue(evaluated.results().stream().anyMatch(result ->
        result.reasonCode().equals("TABLE_NUMBER_SEQUENCE_MISMATCH")
            && result.judgement() == Judgement.FAIL && result.source().equals(duplicate.source())),
        evaluated.results().toString());
    assertEquals(new RuleRun("TAB-05", "TableRuleModule", 3, 1, 2, null),
        run(evaluated, "TAB-05"));
  }

  private static RuleModule.Evaluation sequence(List<String> texts) {
    var captions = new ArrayList<ParagraphModel>();
    var tables = new ArrayList<TableModel>();
    for (int index = 0; index < texts.size(); index++) {
      var caption = paragraph(texts.get(index), index * 2 + 1, "宋体", 21);
      captions.add(caption);
      tables.add(table(index * 2 + 2, caption, true, false,
          TableModel.FlowPosition.INLINE_BODY, true));
    }
    return evaluate(tables, captions);
  }

  private static RuleModule.Evaluation evaluate(List<TableModel> tables,
      List<ParagraphModel> captions) {
    var paragraphs = new ArrayList<ParagraphModel>();
    paragraphs.add(paragraph("第一章  绪论", 0, "黑体", 32));
    paragraphs.addAll(captions);
    var document = new ParsedDocument("source", paragraphs, List.of(), List.of(), tables,
        List.of(), List.of());
    return new TableRuleModule().evaluate(document, RuleSet.schoolV1());
  }

  private static TableModel table(int index, ParagraphModel caption, boolean captionBefore,
      boolean layoutNeedsReview, TableModel.FlowPosition flow, boolean completeBorders) {
    return new TableModel(source(index), caption == null ? null : caption.source(),
        caption == null ? null : caption.runs().getFirst().text(), 2, 2,
        completeBorders, completeBorders, completeBorders, false, captionBefore, layoutNeedsReview,
        false, List.of(), List.of(), List.of("项目", "结果"), null, null, false, false,
        null, false, true, true, false, List.of(), List.of(), null, flow);
  }

  private static ParagraphModel paragraph(String text, int index, String font, int size) {
    var source = new SourceAddress("word/document.xml", List.of(0, index), 0, text.length());
    return paragraph(text, source, font, size);
  }

  private static ParagraphModel paragraph(String text, SourceAddress source, String font, int size) {
    var run = new RunModel(text, "Times New Roman", "Times New Roman", font, null,
        size, null, false, null, source);
    return new ParagraphModel(List.of(run), null, null, null, 360, "auto", source,
        null, null, "center");
  }

  private static SourceAddress source(int index) {
    return new SourceAddress("word/document.xml", List.of(0, index), 0, 0);
  }

  private static RuleRun run(RuleModule.Evaluation evaluation, String rule) {
    return evaluation.ruleRuns().stream().filter(item -> item.ruleId().equals(rule))
        .findFirst().orElseThrow();
  }
}
