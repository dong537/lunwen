package cn.luwneshacha.platform.handbook;

import java.util.*;

public record HandbookResult(String schemaVersion,String rulesetVersion,Overall overall,
    int problemCount,int reviewCount,List<Material> materials) {
  public static final String SCHEMA_VERSION = "1.0";
  public static final String LEGACY_RULESET_VERSION = "handbook-2026-12-v1";
  public static final String OLDER_RULESET_VERSION = "handbook-2026-12-v2";
  public static final String PREVIOUS_RULESET_VERSION = "handbook-2026-12-v4";
  public static final String LEGACY_V3_RULESET_VERSION = "handbook-2026-12-v3";
  public static final String CURRENT_RULESET_VERSION = "handbook-2026-12-v5";

  public enum Overall { HAS_ISSUES, NO_ISSUES_IN_CHECKED_SCOPE, INCOMPLETE }
  public enum MaterialType { TASK_ASSIGNMENT, PROPOSAL }
  public enum Recognition { FOUND, NOT_FOUND, AMBIGUOUS }
  public enum Coverage { CHECKED, UNAVAILABLE }
  public enum RuleStatus { PASS, FAIL, REVIEW, NOT_APPLICABLE }
  public record Issue(String ruleCode,String ruleName,RuleStatus status,String message,String location) {
    public Issue {
      required(ruleCode,"规则编号");required(ruleName,"规则名称");required(message,"规则说明");required(location,"材料位置");
      if(status==null) throw new IllegalArgumentException("规则状态不能为空");
    }
  }
  public record Material(MaterialType type,String name,Recognition recognition,Coverage coverage,
      Integer problemCount,List<Issue> issues) {
    public Material {
      if(type==null || recognition==null || coverage==null) throw new IllegalArgumentException("材料状态不能为空");
      required(name,"材料名称");
      if(issues==null || issues.isEmpty() || issues.stream().anyMatch(Objects::isNull))
        throw new IllegalArgumentException("材料必须包含有效的检查结果");
      issues=List.copyOf(issues);
      if(issues.stream().map(Issue::ruleCode).distinct().count()!=issues.size())
        throw new IllegalArgumentException("同一材料不能包含重复规则");
      long failures=issues.stream().filter(i->i.status()==RuleStatus.FAIL).count();
      if(recognition==Recognition.FOUND) {
        if(coverage!=Coverage.CHECKED || problemCount==null || problemCount.longValue()!=failures)
          throw new IllegalArgumentException("已识别材料的问题数必须与检查结果一致");
      } else if(coverage!=Coverage.UNAVAILABLE || problemCount!=null ||
          issues.stream().anyMatch(i->i.status()!=RuleStatus.REVIEW)) {
        throw new IllegalArgumentException("未唯一识别的材料只能包含待核验结果且不得带问题数");
      }
    }
  }
  public HandbookResult {
    if(!SCHEMA_VERSION.equals(schemaVersion) || !isSupportedRulesetVersion(rulesetVersion))
      throw new IllegalArgumentException("不支持的手册结果版本");
    if(overall==null || materials==null || materials.stream().anyMatch(Objects::isNull))
      throw new IllegalArgumentException("手册结果不能为空");
    materials=List.copyOf(materials);
    if(materials.size()!=2 || materials.stream().map(Material::type).distinct().count()!=2)
      throw new IllegalArgumentException("手册结果必须且只能包含任务书和开题报告");
    long failures=materials.stream().flatMap(m->m.issues().stream()).filter(i->i.status()==RuleStatus.FAIL).count();
    long reviews=materials.stream().flatMap(m->m.issues().stream()).filter(i->i.status()==RuleStatus.REVIEW).count();
    boolean unavailable=materials.stream().anyMatch(m->m.recognition()!=Recognition.FOUND || m.coverage()!=Coverage.CHECKED);
    Overall expected=unavailable?Overall.INCOMPLETE:failures>0?Overall.HAS_ISSUES:Overall.NO_ISSUES_IN_CHECKED_SCOPE;
    if(problemCount!=failures || reviewCount!=reviews || overall!=expected)
      throw new IllegalArgumentException("手册汇总必须与两项材料的检查结果一致");
  }
  private static void required(String value,String name) {
    if(value==null || value.isBlank()) throw new IllegalArgumentException(name+"不能为空");
  }

  private static boolean isSupportedRulesetVersion(String rulesetVersion) {
    return CURRENT_RULESET_VERSION.equals(rulesetVersion)
        || PREVIOUS_RULESET_VERSION.equals(rulesetVersion)
        || LEGACY_V3_RULESET_VERSION.equals(rulesetVersion)
        || OLDER_RULESET_VERSION.equals(rulesetVersion)
        || LEGACY_RULESET_VERSION.equals(rulesetVersion);
  }
}
