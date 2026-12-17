package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

class HandbookTasksTest {
  private static Issue pass(String code, String location) {
    return new Issue(code, "已填写", RuleStatus.PASS, "字段已填写", location);
  }

  @Test
  void taskBoundaryAcceptsOnlyTheTwoCheckedHandbookMaterials() {
    var task = new Material(MaterialType.TASK_ASSIGNMENT, "任务书", Recognition.FOUND,
        Coverage.CHECKED, 0, List.of(pass("HB-TASK-01", "任务书 / 论文题目")));
    var proposal = new Material(MaterialType.PROPOSAL, "开题报告", Recognition.FOUND,
        Coverage.CHECKED, 0, List.of(pass("HB-PROPOSAL-01", "开题报告 / 论文题目")));
    var result = new HandbookResult("1.0", HandbookResult.CURRENT_RULESET_VERSION,
        Overall.NO_ISSUES_IN_CHECKED_SCOPE, 0, 0, List.of(task, proposal));

    assertDoesNotThrow(() -> HandbookTasks.validateResult(result));
  }

  @Test
  void historicalV1ThroughV4ResultsMayBeReadButCannotBePublishedAsNewInspections() {
    var task = new Material(MaterialType.TASK_ASSIGNMENT, "任务书", Recognition.FOUND,
        Coverage.CHECKED, 0, List.of(pass("HB-TASK-01", "任务书 / 论文题目")));
    var proposal = new Material(MaterialType.PROPOSAL, "开题报告", Recognition.FOUND,
        Coverage.CHECKED, 0, List.of(pass("HB-PROPOSAL-01", "开题报告 / 论文题目")));
    for (String rulesetVersion : List.of(HandbookResult.LEGACY_RULESET_VERSION,
        HandbookResult.OLDER_RULESET_VERSION,HandbookResult.LEGACY_V3_RULESET_VERSION,
        HandbookResult.PREVIOUS_RULESET_VERSION)) {
      var historical = new HandbookResult("1.0", rulesetVersion,
          Overall.NO_ISSUES_IN_CHECKED_SCOPE, 0, 0, List.of(task, proposal));
      assertThrows(IllegalArgumentException.class, () -> HandbookTasks.validateResult(historical));
    }
  }

  @Test
  void lifecycleTransactionsStayWithinSixtySecondCommitBudget() {
    var repository = mock(HandbookInspectionRepository.class);
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
    var id = UUID.randomUUID();
    var now = Instant.now();
    var claim = new HandbookTasks.Claim(id, "handbooks/" + id, 1, now, 3, "a".repeat(64));
    when(repository.candidates(any(), any(), any())).thenReturn(List.of(id));
    when(repository.expired(any(), any(), any())).thenReturn(List.of(id));
    when(repository.findByIdForUpdate(id)).thenReturn(Optional.empty());
    var tasks = new HandbookTasks(repository, manager, new HandbookProperties(true, Duration.ofMinutes(18)));
    var task = new Material(MaterialType.TASK_ASSIGNMENT, "任务书", Recognition.FOUND,
        Coverage.CHECKED, 0, List.of(pass("HB-TASK-01", "任务书 / 论文题目")));
    var proposal = new Material(MaterialType.PROPOSAL, "开题报告", Recognition.FOUND,
        Coverage.CHECKED, 0, List.of(pass("HB-PROPOSAL-01", "开题报告 / 论文题目")));
    var result = new HandbookResult("1.0", HandbookResult.CURRENT_RULESET_VERSION,
        Overall.NO_ISSUES_IN_CHECKED_SCOPE, 0, 0, List.of(task, proposal));

    tasks.claim(now);
    tasks.succeed(claim, result, new HandbookMarkedArtifact(1,10,"a".repeat(64)), now);
    tasks.fail(claim, true, "INSPECTION_TIMEOUT", "检查超时", now);
    tasks.recoverExpired(now);

    verify(manager, times(4)).getTransaction(argThat(
        (TransactionDefinition definition) -> definition.getTimeout() == 60));
  }
}
