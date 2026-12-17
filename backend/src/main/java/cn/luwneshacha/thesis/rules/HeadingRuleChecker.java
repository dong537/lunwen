package cn.luwneshacha.thesis.rules;

import cn.luwneshacha.thesis.document.HeadingFormatting;
import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Preserves thesis document-context exclusions and delegates single-paragraph
 * title classification and formatting to the shared format-rules module.
 */
final class HeadingRuleChecker {
  private static final Pattern TOC_ENTRY =
      Pattern.compile(".+(?:\\.{2,}|……+|\\t|[\\p{Zs}]{2,})\\s*\\d+$");

  private final HeadingRules sharedRules;
  private final DocumentRegionClassifier regions = new DocumentRegionClassifier();

  HeadingRuleChecker(ParagraphFormatChecker paragraphFormatChecker) {
    this.sharedRules = new HeadingRules(paragraphFormatChecker);
  }

  List<CheckResult> check(ParagraphModel paragraph, RuleSet rules,
      boolean insideTable, boolean namedSectionTitle) {
    return check(paragraph, rules, insideTable, namedSectionTitle, ignored -> { });
  }

  /** Reports each invoked check while its input heading/run is still in scope. */
  List<CheckResult> check(ParagraphModel paragraph, RuleSet rules,
      boolean insideTable, boolean namedSectionTitle, Consumer<CheckResult> candidate) {
    if (insideTable || namedSectionTitle || regions.hasDefiniteContentsEvidence(paragraph)
        || TOC_ENTRY.matcher(paragraphText(paragraph)).matches()) return List.of();
    return sharedRules.check(paragraph, rules, candidate);
  }

  int headingLevel(ParagraphModel paragraph) {
    if (regions.hasDefiniteContentsEvidence(paragraph)) return 0;
    return sharedRules.headingLevel(paragraph);
  }

  List<CheckResult> checkEmbeddedHeading(List<RunModel> runs, SourceAddress source, int level) {
    return sharedRules.checkEmbeddedHeading(runs, source, level);
  }

  CheckResult checkHeadingFont(RunModel run, int level) {
    return checkHeadingFont(run, level, "HEADING-FONT");
  }

  CheckResult checkHeadingFont(RunModel run, int level, String ruleId) {
    return sharedRules.checkHeadingFont(run, level, ruleId);
  }

  boolean hasHeadingEvidence(ParagraphModel paragraph) {
    return sharedRules.hasHeadingEvidence(paragraph);
  }

  boolean isLowerHeading(String text) {
    return sharedRules.isLowerHeading(text);
  }

  private static String paragraphText(HeadingFormatting paragraph) {
    return paragraph.runs().stream().map(RunModel::text).reduce("", String::concat).trim();
  }
}
