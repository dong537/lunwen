package cn.luwneshacha.thesis.rules;

import cn.luwneshacha.thesis.document.ReferenceEntryModel;
import cn.luwneshacha.thesis.document.UnparsedReference;
import java.util.List;
import java.util.Map;

/** Immutable results for the bibliography-only rules, without thesis-body citation checks. */
public record ReferenceAuditResult(
    List<ReferenceEntryModel> entries,
    List<CheckResult> findings,
    Map<String, RuleCoverage> coverage,
    List<UnparsedReference> unparsed) {
  public ReferenceAuditResult {
    entries = List.copyOf(entries);
    findings = List.copyOf(findings);
    coverage = Map.copyOf(coverage);
    unparsed = List.copyOf(unparsed);
  }
}
