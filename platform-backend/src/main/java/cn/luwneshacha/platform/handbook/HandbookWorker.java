package cn.luwneshacha.platform.handbook;

import cn.luwneshacha.platform.storage.CosObjectStorage;
import cn.luwneshacha.platform.storage.ObjectStorage;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Owns source IO and bounded parsing; lifecycle writes remain fenced by HandbookTasks. */
@Component
@ConditionalOnProperty(name="platform.handbook.enabled",havingValue="true",matchIfMissing=true)
public class HandbookWorker {
  private static final Logger log=LoggerFactory.getLogger(HandbookWorker.class);
  private static final Duration INSPECTION_BUDGET=Duration.ofMinutes(2);
  private final HandbookTasks tasks;
  private final HandbookInspectionRepository repository;
  private final ObjectStorage storage;
  private final HandbookInspector inspector;
  private final HandbookMarkedDocument markedDocument;
  private final Path temporaryRoot;
  private final Duration inspectionBudget;
  private final ExecutorService parser;

  @Autowired
  public HandbookWorker(HandbookTasks tasks,HandbookInspectionRepository repository,
      ObjectStorage storage,HandbookInspector inspector,HandbookMarkedDocument markedDocument) {
    this(tasks,repository,storage,inspector,Path.of(System.getProperty("java.io.tmpdir")),INSPECTION_BUDGET,markedDocument);
  }

  HandbookWorker(HandbookTasks tasks,HandbookInspectionRepository repository,
      ObjectStorage storage,HandbookInspector inspector,Path temporaryRoot) {
    this(tasks,repository,storage,inspector,temporaryRoot,INSPECTION_BUDGET,new HandbookMarkedDocument());
  }

  HandbookWorker(HandbookTasks tasks,HandbookInspectionRepository repository,
      ObjectStorage storage,HandbookInspector inspector,Path temporaryRoot,Duration inspectionBudget) {
    this(tasks,repository,storage,inspector,temporaryRoot,inspectionBudget,new HandbookMarkedDocument());
  }

  private HandbookWorker(HandbookTasks tasks,HandbookInspectionRepository repository,
      ObjectStorage storage,HandbookInspector inspector,Path temporaryRoot,Duration inspectionBudget,
      HandbookMarkedDocument markedDocument) {
    if(inspectionBudget==null || inspectionBudget.isZero() || inspectionBudget.isNegative()
        || inspectionBudget.compareTo(INSPECTION_BUDGET)>0)
      throw new IllegalArgumentException("handbook parsing budget must be within two minutes");
    this.tasks=tasks;this.repository=repository;this.storage=storage;this.inspector=inspector;this.markedDocument=markedDocument;
    this.temporaryRoot=temporaryRoot;this.inspectionBudget=inspectionBudget;
    // No queue: an uncooperative timed-out parser must not accumulate threads or waiting documents.
    parser=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new SynchronousQueue<>(),
        Thread.ofPlatform().daemon(true).name("handbook-parser-",0).factory(),
        new ThreadPoolExecutor.AbortPolicy());
  }

  @Scheduled(fixedDelayString="${platform.handbook.poll-delay-ms:3000}")
  public void poll() {
    try {
      tasks.recoverExpired(Instant.now());
      tasks.claim(Instant.now()).ifPresent(this::process);
    } catch(RuntimeException error) {
      log.error("handbook_worker_poll_failed errorType={}",error.getClass().getSimpleName());
    }
  }

  public void process(HandbookTasks.Claim claim) {
    Path directory=null;
    boolean markedUploadMayExist=false;
    boolean preserveMarkedArtifact=false;
    try {
      if(Thread.currentThread().isInterrupted())
        throw new CancellationException("handbook processing interrupted");
      directory=Files.createTempDirectory(temporaryRoot,"handbook-attempt-");
      Path source=directory.resolve("original.docx");
      long deadline=System.nanoTime()+CosObjectStorage.REQUEST_BUDGET.toNanos();
      HandbookFiles.Evidence evidence;
      try(var stored=storage.get(claim.directory()+"/original.docx")) {
        long remaining=deadline-System.nanoTime();
        if(remaining<=0) throw new IOException("handbook source read deadline exceeded");
        evidence=HandbookFiles.save(stored.stream(),source,Duration.ofNanos(remaining));
      }
      // Content-Length is not source evidence. Both the actual bytes and their digest must agree.
      if(evidence.size()!=claim.fileSize() || !evidence.sha256().equals(claim.sha256())) {
        recordFailure(claim,false,"ORIGINAL_INTEGRITY_FAILED","保存的手册原稿与上传记录不一致，请重新上传");
        return;
      }
      HandbookResult result=inspect(source);
      HandbookTasks.validateResult(result);
      Path marked=directory.resolve("marked.docx");
      HandbookFiles.Evidence markedEvidence;
      try {
        markedDocument.generate(source,marked,result);
        markedEvidence=HandbookFiles.evidence(marked,Duration.ofMinutes(2));
      } catch(HandbookMarkedDocument.TooLarge|HandbookFiles.TooLarge error) {
        recordFailure(claim,false,"MARKED_ARTIFACT_TOO_LARGE","生成的批注手册超过 50 MiB，请重新上传较小的手册");
        return;
      }
      var artifact=new HandbookMarkedArtifact(claim.attempt(),markedEvidence.size(),markedEvidence.sha256());
      markedUploadMayExist=true;
      try(var content=Files.newInputStream(marked)) {
        storage.put(claim.markedKey(),content,artifact.size(),HandbookFiles.DOCX);
      }
      preserveMarkedArtifact=complete(claim,result,artifact);
    } catch(HandbookFiles.TooLarge error) {
      recordFailure(claim,false,"ORIGINAL_INTEGRITY_FAILED","保存的手册原稿大小异常，请重新上传");
    } catch(HandbookDocumentException error) {
      recordFailure(claim,false,"INVALID_DOCX","手册文件无法解析为有效的 DOCX，请检查后重新上传");
    } catch(InterruptedException error) {
      Thread.currentThread().interrupt();
      recordFailure(claim,true,"INSPECTION_TIMEOUT","手册检查已中断，将自动重试；持续失败时请重新上传");
    } catch(TimeoutException|CancellationException error) {
      recordFailure(claim,true,"INSPECTION_TIMEOUT","手册检查超时，将自动重试；持续失败时请重新上传");
    } catch(RejectedExecutionException error) {
      recordFailure(claim,true,"INSPECTION_BUSY","手册检查服务暂时繁忙，将自动重试");
    } catch(IOException error) {
      recordFailure(claim,true,"STORAGE_UNAVAILABLE","暂时无法读取手册原稿，将自动重试");
    } catch(RuntimeException error) {
      log.warn("handbook_inspection_failed inspection={} attempt={} errorType={}",
          claim.id(),claim.attempt(),error.getClass().getSimpleName());
      recordFailure(claim,true,"INSPECTION_FAILED","手册检查暂时失败，将自动重试；持续失败时请重新上传");
    } finally {
      if(markedUploadMayExist && !preserveMarkedArtifact) cleanupMarkedArtifact(claim);
      cleanup(directory,claim);
    }
  }

  private HandbookResult inspect(Path source) throws InterruptedException,TimeoutException {
    Future<HandbookResult> future=parser.submit(()->inspector.inspect(source));
    try {
      return future.get(inspectionBudget.toNanos(),TimeUnit.NANOSECONDS);
    } catch(ExecutionException error) {
      if(error.getCause() instanceof RuntimeException cause) throw cause;
      if(error.getCause() instanceof Error cause) throw cause;
      throw new IllegalStateException("handbook parser failed",error.getCause());
    } finally {
      if(!future.isDone()) future.cancel(true);
    }
  }

  private boolean complete(HandbookTasks.Claim claim,HandbookResult result,HandbookMarkedArtifact artifact) {
    try {
      if(!tasks.succeed(claim,result,artifact,Instant.now())) {
        log.warn("handbook_completion_fenced inspection={} attempt={}",claim.id(),claim.attempt());
        return false;
      }
      return true;
    } catch(RuntimeException error) {
      log.warn("handbook_completion_uncertain inspection={} attempt={} errorType={}",
          claim.id(),claim.attempt(),error.getClass().getSimpleName());
      // A transport/commit error is not evidence that the result was rolled back.
      try {
        var saved=repository.findById(claim.id()).orElse(null);
        if(saved!=null && saved.getStatus()==HandbookStatus.SUCCESS) {
          if(!artifact.equals(saved.getMarkedArtifact()))
            log.error("handbook_completion_artifact_mismatch inspection={} attempt={}",claim.id(),claim.attempt());
          return true;
        }
        if(saved!=null && saved.getStatus()==HandbookStatus.PROCESSING
            && saved.getAttempts()==claim.attempt() && Objects.equals(saved.getStartedAt(),claim.startedAt()))
          recordFailure(claim,true,"INSPECTION_COMMIT_FAILED","手册检查结果暂时无法保存，将自动重试");
        else log.info("handbook_completion_reconciled inspection={} attempt={} status={}",
            claim.id(),claim.attempt(),saved==null?"MISSING":saved.getStatus());
      } catch(RuntimeException readError) {
        log.error("handbook_completion_state_unavailable inspection={} attempt={} errorType={}",
            claim.id(),claim.attempt(),readError.getClass().getSimpleName());
        return true;
      }
      return false;
    }
  }

  private void cleanupMarkedArtifact(HandbookTasks.Claim claim) {
    try {storage.deletePrefix(claim.markedPrefix());}
    catch(IOException|RuntimeException error) {
      log.error("handbook_marked_artifact_cleanup_pending inspection={} attempt={} errorType={}",
          claim.id(),claim.attempt(),error.getClass().getSimpleName());
    }
  }

  private void recordFailure(HandbookTasks.Claim claim,boolean retryable,String code,String message) {
    try {
      if(!tasks.fail(claim,retryable,code,message,Instant.now()))
        log.warn("handbook_failure_fenced inspection={} attempt={} code={}",claim.id(),claim.attempt(),code);
    } catch(RuntimeException error) {
      log.warn("handbook_failure_commit_uncertain inspection={} attempt={} code={} errorType={}",
          claim.id(),claim.attempt(),code,error.getClass().getSimpleName());
      try {
        var saved=repository.findById(claim.id()).orElse(null);
        log.info("handbook_failure_reconciled inspection={} attempt={} status={}",
            claim.id(),claim.attempt(),saved==null?"MISSING":saved.getStatus());
      } catch(RuntimeException readError) {
        log.error("handbook_failure_state_unavailable inspection={} attempt={} errorType={}",
            claim.id(),claim.attempt(),readError.getClass().getSimpleName());
      }
      // Leave an unknown outcome for lease recovery; never delete an original or blindly retry a write.
    }
  }

  private void cleanup(Path directory,HandbookTasks.Claim claim) {
    if(directory==null) return;
    try(var files=Files.walk(directory)) {
      for(Path file:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
    } catch(IOException|RuntimeException error) {
      log.error("handbook_local_cleanup_failed inspection={} attempt={} errorType={}",
          claim.id(),claim.attempt(),error.getClass().getSimpleName());
    }
  }

  @PreDestroy
  public void close() {
    parser.shutdownNow();
  }
}
