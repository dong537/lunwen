package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.*;
import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class HandbookResultTest {
  private static final Issue PASS=new Issue("HB-TASK-01","论文题目",RuleStatus.PASS,"已填写","任务书 / 论文题目");
  private static final Issue FAIL=new Issue("HB-TASK-01","论文题目",RuleStatus.FAIL,"论文题目不能为空","任务书 / 论文题目");
  private static final Issue REVIEW=new Issue("HB-STRUCTURE","材料识别",RuleStatus.REVIEW,"未识别材料","任务书");
  private static Material checked(MaterialType type,List<Issue> issues) {
    return new Material(type,type==MaterialType.TASK_ASSIGNMENT?"任务书":"开题报告",Recognition.FOUND,Coverage.CHECKED,
        (int)issues.stream().filter(i->i.status()==RuleStatus.FAIL).count(),issues);
  }
  @Test void checkedCountsAndOverallMustMatchActualIssues() {
    var materials=List.of(checked(MaterialType.TASK_ASSIGNMENT,List.of(FAIL)),checked(MaterialType.PROPOSAL,List.of(PASS)));
    assertDoesNotThrow(()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.HAS_ISSUES,1,0,materials));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.HAS_ISSUES,0,0,materials));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.NO_ISSUES_IN_CHECKED_SCOPE,1,0,materials));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.INCOMPLETE,1,0,materials));
  }
  @Test void incompleteScopeMustRemainUnavailableAndReviewCountMustMatch() {
    assertThrows(IllegalArgumentException.class,()->new Material(MaterialType.TASK_ASSIGNMENT,"任务书",Recognition.NOT_FOUND,Coverage.CHECKED,0,List.of(REVIEW)));
    assertThrows(IllegalArgumentException.class,()->new Material(MaterialType.TASK_ASSIGNMENT,"任务书",Recognition.NOT_FOUND,Coverage.UNAVAILABLE,null,List.of(PASS)));
    var missing=new Material(MaterialType.TASK_ASSIGNMENT,"任务书",Recognition.NOT_FOUND,Coverage.UNAVAILABLE,null,List.of(REVIEW));
    var materials=List.of(missing,checked(MaterialType.PROPOSAL,List.of(PASS)));
    assertDoesNotThrow(()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.INCOMPLETE,0,1,materials));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.INCOMPLETE,0,0,materials));
  }
  @Test void materialCountAndRuleIdentityAreValidated() {
    assertThrows(IllegalArgumentException.class,()->new Material(MaterialType.TASK_ASSIGNMENT,"任务书",Recognition.FOUND,Coverage.CHECKED,0,List.of(FAIL)));
    assertThrows(IllegalArgumentException.class,()->checked(MaterialType.TASK_ASSIGNMENT,List.of()));
    assertThrows(IllegalArgumentException.class,()->checked(MaterialType.TASK_ASSIGNMENT,List.of(PASS,PASS)));
  }

  @Test void resultMustContainExactlyOneOfEachRequiredMaterial() {
    var task=checked(MaterialType.TASK_ASSIGNMENT,List.of(PASS));
    var proposal=checked(MaterialType.PROPOSAL,List.of(PASS));
    assertDoesNotThrow(()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,List.of(task,proposal)));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,List.of(task)));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,List.of(task,task)));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,List.of(proposal,proposal)));
  }

  @Test void historicalV1ThroughV4JsonRemainReadableAndCurrentV5JsonRoundTrips() throws Exception {
    var materials=List.of(checked(MaterialType.TASK_ASSIGNMENT,List.of(PASS)),
        checked(MaterialType.PROPOSAL,List.of(PASS)));
    var mapper=new ObjectMapper();
    for(String rulesetVersion:List.of(HandbookResult.LEGACY_RULESET_VERSION,
        HandbookResult.OLDER_RULESET_VERSION,HandbookResult.PREVIOUS_RULESET_VERSION,
        HandbookResult.LEGACY_V3_RULESET_VERSION,
        HandbookResult.CURRENT_RULESET_VERSION)) {
      var result=new HandbookResult("1.0",rulesetVersion,Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,materials);
      assertEquals(result,mapper.readValue(mapper.writeValueAsString(result),HandbookResult.class));
    }
  }

  @Test void unsupportedResultVersionsRemainRejected() {
    var materials=List.of(checked(MaterialType.TASK_ASSIGNMENT,List.of(PASS)),
        checked(MaterialType.PROPOSAL,List.of(PASS)));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("1.0","handbook-2026-12-v6",
        Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,materials));
    assertThrows(IllegalArgumentException.class,()->new HandbookResult("2.0",HandbookResult.CURRENT_RULESET_VERSION,
        Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,materials));
  }
}
