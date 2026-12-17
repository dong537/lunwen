package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.luwneshacha.platform.storage.ObjectStorage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandbookWorkerTest {
  @TempDir Path temp;
  private final List<HandbookWorker> workers = new ArrayList<>();

  @AfterEach
  void closeWorkers() {
    workers.forEach(HandbookWorker::close);
    Thread.interrupted();
  }

  @Test
  void processesInspectionAndCleansTemporaryFilesWhileKeepingOriginal() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    when(storage.get("handbooks/" + claim.id() + "/original.docx"))
        .thenReturn(new ObjectStorage.StoredObject(new ByteArrayInputStream(original), original.length));
    var result = validResult();
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenReturn(true);

    worker(tasks, repository, storage, inspector).process(claim);

    verify(inspector).inspect(any(Path.class));
    verify(tasks).succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any());
    verify(tasks, never()).fail(any(), anyBoolean(), anyString(), anyString(), any());
    verify(storage, never()).deletePrefix(anyString());
    assertDirectoryEmpty(temp);
  }

  @Test
  void persistsFailCommentsToAttemptSpecificCosArtifactBeforePublishingSuccess() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    var result = resultWithFail();
    Map<String, byte[]> uploaded = new HashMap<>();
    when(storage.get(claim.directory() + "/original.docx"))
        .thenReturn(new ObjectStorage.StoredObject(new ByteArrayInputStream(original), original.length));
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    doAnswer(call -> {
      uploaded.put(call.getArgument(0), ((InputStream) call.getArgument(1)).readAllBytes());
      return null;
    }).when(storage).put(anyString(), any(InputStream.class), anyLong(), anyString());
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenReturn(true);

    worker(tasks, repository, storage, inspector).process(claim);

    String key = claim.directory() + "/marked/attempt-" + claim.attempt() + "/marked.docx";
    byte[] marked = uploaded.get(key);
    assertNotNull(marked, "the worker must persist a marked artifact before publishing SUCCESS");
    Map<String, byte[]> parts = new HashMap<>();
    try (var zip = new ZipInputStream(new ByteArrayInputStream(marked))) {
      for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry())
        parts.put(entry.getName(), zip.readAllBytes());
    }
    assertTrue(parts.containsKey("word/comments.xml"));
    assertTrue(new String(parts.get("word/comments.xml"), StandardCharsets.UTF_8).contains("缺少手册题目"));
    assertFalse(parts.containsKey("word/" + "not-a-comment.xml"));
    var artifact = org.mockito.ArgumentCaptor.forClass(HandbookMarkedArtifact.class);
    var order = inOrder(storage, tasks);
    order.verify(storage).put(eq(key), any(InputStream.class), eq((long) marked.length), anyString());
    order.verify(tasks).succeed(eq(claim), eq(result), artifact.capture(), any());
    assertEquals(claim.attempt(), artifact.getValue().attempt());
    assertEquals(marked.length, artifact.getValue().size());
    assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(marked)),
        artifact.getValue().sha256());
    verify(storage, never()).deletePrefix(anyString());
    verify(tasks, never()).fail(any(), anyBoolean(), anyString(), anyString(), any());
    assertDirectoryEmpty(temp);
  }

  @Test
  void retriesStorageFailureAndDoesNotDeleteOriginal() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    var claim = claim(new byte[] {1, 2, 3});
    when(storage.get(anyString())).thenThrow(new IOException("temporary COS failure"));

    worker(tasks, repository, storage, inspector).process(claim);

    verify(tasks).fail(eq(claim), eq(true), eq("STORAGE_UNAVAILABLE"), anyString(), any());
    verifyNoInteractions(inspector);
    verify(storage, never()).deletePrefix(anyString());
    assertDirectoryEmpty(temp);
  }

  @Test
  void rejectsInvalidDocumentWithoutRetryAndKeepsOriginal() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(new ByteArrayInputStream(original), original.length));
    doThrow(new HandbookDocumentException("invalid docx")).when(inspector).inspect(any(Path.class));

    worker(tasks, repository, storage, inspector).process(claim);

    verify(tasks).fail(eq(claim), eq(false), eq("INVALID_DOCX"), anyString(), any());
    verify(tasks, never()).succeed(any(), any(), any(), any());
    verify(storage, never()).deletePrefix(anyString());
    assertDirectoryEmpty(temp);
  }

  @Test
  void rejectsStoredOriginalWithUnexpectedSizeOrDigestAsTerminalFailure() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] expected = {1, 2, 3};
    var claim = claim(expected);
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(
        new ByteArrayInputStream(new byte[] {3, 2, 1}), expected.length));

    worker(tasks, repository, storage, inspector).process(claim);

    verify(tasks).fail(eq(claim), eq(false), eq("ORIGINAL_INTEGRITY_FAILED"), anyString(), any());
    verifyNoInteractions(inspector);
    verify(storage, never()).deletePrefix(anyString());
    assertDirectoryEmpty(temp);
  }

  @Test
  void fencedAttemptCannotCommitOrTurnIntoFailure() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(new ByteArrayInputStream(original), original.length));
    var result = validResult();
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenReturn(false);

    worker(tasks, repository, storage, inspector).process(claim);

    verify(tasks).succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any());
    verify(storage).deletePrefix(claim.markedPrefix());
    verify(tasks, never()).fail(any(), anyBoolean(), anyString(), anyString(), any());
    assertDirectoryEmpty(temp);
  }

  @Test
  void pollRecoversExpiredWorkBeforeClaimingNextTask() {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    when(tasks.claim(any())).thenReturn(Optional.empty());

    worker(tasks, repository, storage, inspector).poll();

    var order = inOrder(tasks);
    order.verify(tasks).recoverExpired(any());
    order.verify(tasks).claim(any());
  }

  @Test
  void verifiesActualBytesInsteadOfTrustingStoredContentLength() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(
        new ByteArrayInputStream(original), 999));
    var result = validResult();
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenReturn(true);

    worker(tasks, repository, storage, inspector).process(claim);

    verify(tasks).succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any());
    verify(tasks, never()).fail(any(), anyBoolean(), anyString(), anyString(), any());
    assertDirectoryEmpty(temp);
  }

  @Test
  void rejectsActualSizeMismatchBeforeInspecting() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    var claim = claim(new byte[] {1, 2, 3});
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(
        new ByteArrayInputStream(new byte[] {1, 2}), claim.fileSize()));

    worker(tasks, repository, storage, inspector).process(claim);

    verify(tasks).fail(eq(claim), eq(false), eq("ORIGINAL_INTEGRITY_FAILED"), anyString(), any());
    verifyNoInteractions(inspector);
    assertDirectoryEmpty(temp);
  }

  @Test
  void timesOutParsingWithoutCreatingUnboundedThreadsWhenParserIgnoresInterruption() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = {1, 2, 3};
    var first = claim(original);
    var second = claim(original);
    when(storage.get(anyString())).thenAnswer(invocation -> new ObjectStorage.StoredObject(
        new ByteArrayInputStream(original), original.length));
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var finished = new CountDownLatch(1);
    when(inspector.inspect(any(Path.class))).thenAnswer(invocation -> {
      entered.countDown();
      try {
        while (release.getCount() != 0) {
          try { release.await(); }
          catch (InterruptedException ignored) { /* Simulate a non-cooperative document parser. */ }
        }
        return validResult();
      } finally { finished.countDown(); }
    });
    var worker = worker(tasks, repository, storage, inspector, Duration.ofMillis(100));
    try {
      assertTimeoutPreemptively(Duration.ofSeconds(5), () -> worker.process(first));
      assertTrue(entered.await(1, TimeUnit.SECONDS));
      assertTimeoutPreemptively(Duration.ofSeconds(5), () -> worker.process(second));

      verify(tasks).fail(eq(first), eq(true), eq("INSPECTION_TIMEOUT"), anyString(), any());
      verify(tasks).fail(eq(second), eq(true), eq("INSPECTION_BUSY"), anyString(), any());
      verify(inspector, times(1)).inspect(any(Path.class));
      verify(tasks, never()).succeed(any(), any(), any(), any());
      verify(storage, never()).deletePrefix(anyString());
    } finally {
      release.countDown();
      assertTrue(finished.await(2, TimeUnit.SECONDS));
    }
    assertDirectoryEmpty(temp);
  }

  @Test
  void rejectsPreInterruptedWorkBeforeSourceReadAndPreservesInterruption() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = {1, 2, 3};
    var claim = claim(original);
    Thread.currentThread().interrupt();

    worker(tasks, repository, storage, inspector).process(claim);

    assertTrue(Thread.currentThread().isInterrupted());
    Thread.interrupted();
    verify(tasks).fail(eq(claim), eq(true), eq("INSPECTION_TIMEOUT"), anyString(), any());
    verify(tasks, never()).succeed(any(), any(), any(), any());
    verifyNoInteractions(storage, inspector);
    assertDirectoryEmpty(temp);
  }

  @Test
  void readsCommittedSuccessAfterUncertainCompletionWithoutTurningItIntoFailure() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    var result = validResult();
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(
        new ByteArrayInputStream(original), original.length));
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenThrow(new IllegalStateException("unknown commit"));
    var saved = processing(claim);
    saved.succeed(result, new HandbookMarkedArtifact(claim.attempt(), 1, "a".repeat(64)), Instant.now());
    when(repository.findById(claim.id())).thenReturn(Optional.of(saved));

    worker(tasks, repository, storage, inspector).process(claim);

    verify(repository).findById(claim.id());
    verify(tasks, never()).fail(any(), anyBoolean(), anyString(), anyString(), any());
    verify(storage, never()).deletePrefix(anyString());
    assertDirectoryEmpty(temp);
  }

  @Test
  void doesNotOverwriteNewAttemptAfterUncertainCompletion() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    var result = validResult();
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(
        new ByteArrayInputStream(original), original.length));
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenThrow(new IllegalStateException("unknown commit"));
    var saved = processing(claim);
    saved.claim(claim.startedAt().plusSeconds(601));
    when(repository.findById(claim.id())).thenReturn(Optional.of(saved));

    worker(tasks, repository, storage, inspector).process(claim);

    verify(repository).findById(claim.id());
    verify(tasks, never()).fail(any(), anyBoolean(), anyString(), anyString(), any());
    assertDirectoryEmpty(temp);
  }

  @Test
  void leavesUnknownCompletionForLeaseRecoveryWhenDatabaseCannotBeRead() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    var result = validResult();
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(
        new ByteArrayInputStream(original), original.length));
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenThrow(new IllegalStateException("unknown commit"));
    when(repository.findById(claim.id())).thenThrow(new IllegalStateException("database unavailable"));

    assertDoesNotThrow(() -> worker(tasks, repository, storage, inspector).process(claim));

    verify(tasks, never()).fail(any(), anyBoolean(), anyString(), anyString(), any());
    verify(storage, never()).deletePrefix(anyString());
    assertDirectoryEmpty(temp);
  }

  @Test
  void retriesOnlyIfRereadShowsSameAttemptStillProcessing() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    byte[] original = handbookDocx();
    var claim = claim(original);
    var result = validResult();
    when(storage.get(anyString())).thenReturn(new ObjectStorage.StoredObject(
        new ByteArrayInputStream(original), original.length));
    when(inspector.inspect(any(Path.class))).thenReturn(result);
    when(tasks.succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any())).thenThrow(new IllegalStateException("unknown commit"));
    when(repository.findById(claim.id())).thenReturn(Optional.of(processing(claim)));

    worker(tasks, repository, storage, inspector).process(claim);

    var order = inOrder(tasks, repository);
    order.verify(tasks).succeed(eq(claim), eq(result), any(HandbookMarkedArtifact.class), any());
    order.verify(repository).findById(claim.id());
    order.verify(tasks).fail(eq(claim), eq(true), eq("INSPECTION_COMMIT_FAILED"), anyString(), any());
    verify(storage).deletePrefix(claim.markedPrefix());
    assertDirectoryEmpty(temp);
  }

  @Test
  void preservesOriginalWhenFailureStateCommitIsUncertain() throws Exception {
    var tasks = mock(HandbookTasks.class);
    var repository = mock(HandbookInspectionRepository.class);
    var storage = mock(ObjectStorage.class);
    var inspector = mock(HandbookInspector.class);
    var claim = claim(new byte[] {1, 2, 3});
    when(storage.get(anyString())).thenThrow(new IOException("temporary failure"));
    when(tasks.fail(eq(claim), eq(true), eq("STORAGE_UNAVAILABLE"), anyString(), any()))
        .thenThrow(new IllegalStateException("unknown failure commit"));
    when(repository.findById(claim.id())).thenReturn(Optional.of(processing(claim)));

    assertDoesNotThrow(() -> worker(tasks, repository, storage, inspector).process(claim));

    verify(repository).findById(claim.id());
    verify(tasks, times(1)).fail(eq(claim), eq(true), anyString(), anyString(), any());
    verify(storage, never()).deletePrefix(anyString());
    assertDirectoryEmpty(temp);
  }

  private HandbookWorker worker(HandbookTasks tasks, HandbookInspectionRepository repository,
      ObjectStorage storage, HandbookInspector inspector) {
    var worker = new HandbookWorker(tasks, repository, storage, inspector, temp);
    workers.add(worker);
    return worker;
  }

  private HandbookWorker worker(HandbookTasks tasks, HandbookInspectionRepository repository,
      ObjectStorage storage, HandbookInspector inspector, Duration budget) {
    var worker = new HandbookWorker(tasks, repository, storage, inspector, temp, budget);
    workers.add(worker);
    return worker;
  }

  private static HandbookTasks.Claim claim(byte[] source) throws Exception {
    var id = UUID.randomUUID();
    return new HandbookTasks.Claim(id, "handbooks/" + id, 1,
        java.time.Instant.now(), source.length, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source)));
  }

  private static HandbookResult validResult() {
    var task = new HandbookResult.Material(HandbookResult.MaterialType.TASK_ASSIGNMENT, "任务书",
        HandbookResult.Recognition.FOUND, HandbookResult.Coverage.CHECKED, 0,
        List.of(new HandbookResult.Issue("HB-TASK-01", "论文题目", HandbookResult.RuleStatus.PASS,
            "已填写", "任务书 / 论文题目")));
    var proposal = new HandbookResult.Material(HandbookResult.MaterialType.PROPOSAL, "开题报告",
        HandbookResult.Recognition.FOUND, HandbookResult.Coverage.CHECKED, 0,
        List.of(new HandbookResult.Issue("HB-PROPOSAL-01", "论文题目", HandbookResult.RuleStatus.PASS,
            "已填写", "开题报告 / 论文题目")));
    return new HandbookResult(HandbookResult.SCHEMA_VERSION, HandbookResult.CURRENT_RULESET_VERSION,
        HandbookResult.Overall.NO_ISSUES_IN_CHECKED_SCOPE,
        0, 0, List.of(task, proposal));
  }

  private static HandbookResult resultWithFail() {
    var task = new HandbookResult.Material(HandbookResult.MaterialType.TASK_ASSIGNMENT, "任务书",
        HandbookResult.Recognition.FOUND, HandbookResult.Coverage.CHECKED, 1,
        List.of(new HandbookResult.Issue("HB-TASK-01", "论文题目", HandbookResult.RuleStatus.FAIL,
            "缺少手册题目", "任务书 / 论文题目")));
    var proposal = new HandbookResult.Material(HandbookResult.MaterialType.PROPOSAL, "开题报告",
        HandbookResult.Recognition.FOUND, HandbookResult.Coverage.CHECKED, 0,
        List.of(new HandbookResult.Issue("HB-PROPOSAL-01", "论文题目", HandbookResult.RuleStatus.PASS,
            "已填写", "开题报告 / 论文题目")));
    return new HandbookResult(HandbookResult.SCHEMA_VERSION, HandbookResult.CURRENT_RULESET_VERSION,
        HandbookResult.Overall.HAS_ISSUES,
        1, 0, List.of(task, proposal));
  }

  private static byte[] handbookDocx() throws IOException {
    try (var document = new XWPFDocument(); var output = new ByteArrayOutputStream()) {
      document.createParagraph().createRun().setText("任务书");
      document.createParagraph().createRun().setText("论文题目");
      document.write(output);
      return output.toByteArray();
    }
  }

  private static HandbookInspection processing(HandbookTasks.Claim claim) {
    var item = new HandbookInspection(claim.id(), 1, "handbook.docx", claim.fileSize(), claim.sha256(),
        claim.startedAt().minusSeconds(1));
    item.confirmUploaded(claim.startedAt());
    item.claim(claim.startedAt());
    return item;
  }

  private void assertDirectoryEmpty(Path directory) throws IOException {
    try (var files = Files.list(directory)) {
      assertEquals(0, files.count());
    }
  }
}
