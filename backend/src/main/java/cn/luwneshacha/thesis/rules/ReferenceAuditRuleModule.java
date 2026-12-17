package cn.luwneshacha.thesis.rules;

import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.document.ParsedDocument;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.LinkedHashMap;
import java.util.List;

/** Adapts parsed thesis evidence to the bibliography rules shared with handbooks. */
final class ReferenceAuditRuleModule implements RuleModule {
  @Override
  public List<CheckResult> check(ParsedDocument document, RuleSet rules) {
    return evaluate(document, rules).results();
  }

  @Override
  public Evaluation evaluate(ParsedDocument document, RuleSet rules) {
    var formatting = new LinkedHashMap<SourceAddress, ParagraphModel>();
    for (var paragraph : document.paragraphs()) formatting.put(paragraph.source(), paragraph);
    // A thesis requires a bibliography even when the heading or every entry is missing.
    SourceAddress sectionSource = document.paragraphs().stream().findFirst()
        .map(ParagraphModel::source).orElse(null);
    var audit = ReferenceRules.audit(document.references(), document.unparsedReferences(), formatting,
        rules, sectionSource);
    var runs = audit.coverage().entrySet().stream()
        .filter(entry -> entry.getValue().candidateCount() > 0)
        .map(entry -> new RuleRun(entry.getKey(), getClass().getSimpleName(),
            entry.getValue().candidateCount(), entry.getValue().knownCount(),
            entry.getValue().unknownCount(), null)).toList();
    return new Evaluation(audit.findings(), runs);
  }
}
