package cn.luwneshacha.thesis.document;

import cn.luwneshacha.thesis.rules.CheckResult;
import cn.luwneshacha.thesis.rules.ReferenceRules;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.util.List;
import java.util.Map;

public final class ReferenceTestSupport {
  private ReferenceTestSupport() {}

  public static List<ReferenceEntryModel> parse(List<ParagraphModel> paragraphs) {
    return new ReferenceEntryParser().parseDocument(paragraphs.stream().map(paragraph ->
        new ReferenceTextEvidence(paragraph.runs().stream().map(RunModel::text)
            .reduce("", String::concat), paragraph.source(), paragraph.numberingLabel(),
            paragraph.numberingSeparatorSpaces(), paragraph.numberingFormatTrailingSpaces(),
            paragraph.automaticNumberingActive(), false)).toList()).entries();
  }

  public static List<CheckResult> checkEntries(List<ReferenceEntryModel> entries) {
    return ReferenceRules.audit(entries, List.of(), Map.of(), RuleSet.schoolV1()).findings()
        .stream().filter(result -> "REF-04".equals(result.ruleId())
            || "REF-07".equals(result.ruleId())).toList();
  }
}
