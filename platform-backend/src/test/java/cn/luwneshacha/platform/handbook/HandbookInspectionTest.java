package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import static cn.luwneshacha.platform.handbook.HandbookResult.*;
import java.time.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HandbookInspectionTest {
  final Instant now=Instant.parse("2026-12-02T00:00:00Z");
  HandbookInspection pending() {return new HandbookInspection(UUID.randomUUID(),1L,"手册.docx",10L,"a".repeat(64),now);}
  @Test void cannotClaimUntilUploadIsConfirmedAndFailedCheckKeepsOriginal() {
    var item=pending();
    assertFalse(item.canClaim(now,now.minusSeconds(60)));
    item.confirmUploaded(now.plusSeconds(1));
    assertTrue(item.canClaim(now.plusSeconds(1),now.minusSeconds(60)));
    item.claim(now.plusSeconds(2));
    item.failAttempt("INVALID_DOCX","文件损坏",false,now.plusSeconds(3));
    assertEquals(HandbookStatus.FAILED,item.getStatus());
    assertTrue(item.isOriginalAvailable());
    assertNull(item.getResult());
  }
  @Test void retriesStopAtThreeAndExpiredLeaseRejectsStaleCompletion() {
    var item=pending();item.confirmUploaded(now);
    item.claim(now);
    assertFalse(item.owns(1,now,now.plusSeconds(61),Duration.ofSeconds(60)));
    item.failAttempt("STORAGE_UNAVAILABLE","暂不可用",true,now.plusSeconds(1));
    assertFalse(item.canClaim(now.plusSeconds(10),now.minusSeconds(60)));
    item.claim(now.plusSeconds(32));
    assertFalse(item.owns(1,now,now.plusSeconds(33),Duration.ofMinutes(1)));
    item.failAttempt("STORAGE_UNAVAILABLE","暂不可用",true,now.plusSeconds(33));
    item.claim(now.plusSeconds(64));
    item.failAttempt("STORAGE_UNAVAILABLE","暂不可用",true,now.plusSeconds(65));
    assertEquals(HandbookStatus.FAILED,item.getStatus());
    assertEquals(3,item.getAttempts());
    assertFalse(item.canClaim(now.plusSeconds(120),now.plusSeconds(60)));
  }
  @Test void expiredUploadDoesNotBecomeRunnableButConfirmedOriginalRemainsDownloadable() {
    var item=pending();
    item.confirmUploaded(now.plus(HandbookInspection.UPLOAD_RESERVATION).plusSeconds(1));
    assertEquals(HandbookStatus.FAILED,item.getStatus());
    assertEquals("UPLOAD_EXPIRED",item.getErrorCode());
    assertTrue(item.isOriginalAvailable());
  }

  @Test void successPublishesOneImmutableResultAndCannotBeReclaimedOrOverwritten() {
    var item=pending();item.confirmUploaded(now.plusSeconds(1));item.claim(now.plusSeconds(2));
    var result=new HandbookResult("1.0","handbook-2026-12-v1",Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,List.of(
        new Material(MaterialType.TASK_ASSIGNMENT,"任务书",Recognition.FOUND,Coverage.CHECKED,0,
            List.of(new Issue("HB-TASK-01","论文题目",RuleStatus.PASS,"已填写","任务书 / 论文题目"))),
        new Material(MaterialType.PROPOSAL,"开题报告",Recognition.FOUND,Coverage.CHECKED,0,
            List.of(new Issue("HB-PROP-01","论文题目",RuleStatus.PASS,"已填写","开题报告 / 论文题目")))));
    assertTrue(item.owns(1,now.plusSeconds(2),now.plusSeconds(3),Duration.ofMinutes(10)));
    var artifact=new HandbookMarkedArtifact(1,10,"a".repeat(64));
    item.succeed(result,artifact,now.plusSeconds(3));
    assertEquals(HandbookStatus.SUCCESS,item.getStatus());
    assertSame(result,item.getResult());
    assertEquals(artifact,item.getMarkedArtifact());
    assertEquals(now.plusSeconds(3),item.getCompletedAt());
    assertTrue(item.isOriginalAvailable());
    assertNull(item.getErrorCode());assertNull(item.getErrorMessage());
    assertFalse(item.owns(1,now.plusSeconds(2),now.plusSeconds(4),Duration.ofMinutes(10)));
    assertFalse(item.canClaim(now.plusSeconds(1000),now.plusSeconds(400)));
    assertThrows(IllegalStateException.class,()->item.succeed(result,artifact,now.plusSeconds(4)));
    assertThrows(IllegalStateException.class,()->item.failAttempt("LATE_FAILURE","迟到失败",false,now.plusSeconds(4)));
    assertThrows(IllegalStateException.class,()->item.claim(now.plusSeconds(1000)));
    assertSame(result,item.getResult());
    assertEquals(now.plusSeconds(3),item.getCompletedAt());
  }

  @Test void successRequiresAValidArtifactForTheCurrentAttempt() {
    var item=pending();item.confirmUploaded(now);item.claim(now.plusSeconds(1));
    var result=new HandbookResult("1.0","handbook-2026-12-v1",Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,List.of(
        new Material(MaterialType.TASK_ASSIGNMENT,"任务书",Recognition.FOUND,Coverage.CHECKED,0,
            List.of(new Issue("HB-TASK-01","论文题目",RuleStatus.PASS,"已填写","任务书 / 论文题目"))),
        new Material(MaterialType.PROPOSAL,"开题报告",Recognition.FOUND,Coverage.CHECKED,0,
            List.of(new Issue("HB-PROP-01","论文题目",RuleStatus.PASS,"已填写","开题报告 / 论文题目")))));
    assertThrows(IllegalArgumentException.class,()->item.succeed(result,
        new HandbookMarkedArtifact(2,10,"a".repeat(64)),now.plusSeconds(2)));
    assertEquals(HandbookStatus.PROCESSING,item.getStatus());
    assertNull(item.getMarkedArtifact());
  }
}
