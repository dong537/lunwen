package cn.luwneshacha.platform.handbook;

import jakarta.persistence.*;
import java.time.*;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One immutable source upload and its fenced, bounded inspection lifecycle. */
@Entity @Table(name="handbook_inspection")
public class HandbookInspection {
  public static final Duration UPLOAD_RESERVATION=Duration.ofMinutes(10);
  public static final int MAX_ATTEMPTS=3;
  @Id private UUID id;
  @Column(nullable=false) private Long studentId;
  @Column(nullable=false,length=255) private String originalFilename;
  @Column(nullable=false) private long fileSize;
  @Column(nullable=false,length=64) private String originalSha256;
  @Column(nullable=false) private boolean originalAvailable;
  @Enumerated(EnumType.STRING) @Column(nullable=false,length=16) private HandbookStatus status;
  @Column(nullable=false) private int attempts;
  @Column(nullable=false) private Instant uploadExpiresAt;
  private Instant nextAttemptAt;
  private Instant startedAt;
  private Instant completedAt;
  @Column(nullable=false) private Instant createdAt;
  @Column(nullable=false) private Instant updatedAt;
  @Column(length=64) private String errorCode;
  @Column(length=500) private String errorMessage;
  @Column(length=32) private String resultSchemaVersion;
  @Column(length=64) private String rulesetVersion;
  @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition="jsonb") private HandbookResult result;
  @Column(name="marked_artifact_attempt") private Integer markedArtifactAttempt;
  @Column(name="marked_artifact_size") private Long markedArtifactSize;
  @Column(name="marked_artifact_sha256",length=64) private String markedArtifactSha256;
  protected HandbookInspection() {}
  public HandbookInspection(UUID id,long studentId,String filename,long size,String sha256,Instant now) {
    this.id=Objects.requireNonNull(id);this.studentId=studentId;originalFilename=filename;fileSize=size;
    if(size<=0 || sha256==null || !sha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid source evidence");
    originalSha256=sha256;status=HandbookStatus.PENDING;createdAt=now;updatedAt=now;
    uploadExpiresAt=now.plus(UPLOAD_RESERVATION);
  }
  public void confirmUploaded(Instant now) {
    if(originalAvailable) return;
    originalAvailable=true;updatedAt=now;
    if(status!=HandbookStatus.PENDING || now.isAfter(uploadExpiresAt)) {
      status=HandbookStatus.FAILED;completedAt=now;errorCode="UPLOAD_EXPIRED";errorMessage="上传用时过长，请重新上传手册";
    } else nextAttemptAt=now;
  }
  public boolean canClaim(Instant now,Instant cutoff) {
    return originalAvailable && attempts<MAX_ATTEMPTS &&
        (status==HandbookStatus.PENDING && nextAttemptAt!=null && !nextAttemptAt.isAfter(now)
        || status==HandbookStatus.PROCESSING && startedAt!=null && startedAt.isBefore(cutoff));
  }
  public void claim(Instant now) {
    if(!originalAvailable || attempts>=MAX_ATTEMPTS ||
        status!=HandbookStatus.PENDING && status!=HandbookStatus.PROCESSING)
      throw new IllegalStateException("inspection is not claimable");
    status=HandbookStatus.PROCESSING;attempts++;startedAt=now;updatedAt=now;nextAttemptAt=null;
    completedAt=null;errorCode=null;errorMessage=null;
  }
  public boolean owns(int attempt,Instant started,Instant now,Duration lease) {
    return status==HandbookStatus.PROCESSING && attempts==attempt && Objects.equals(startedAt,started)
        && !now.isBefore(startedAt) && now.isBefore(startedAt.plus(lease));
  }
  public void succeed(HandbookResult value,HandbookMarkedArtifact artifact,Instant now) {
    Objects.requireNonNull(artifact,"marked artifact");
    if(artifact.attempt()!=attempts) throw new IllegalArgumentException("marked artifact attempt does not match inspection");
    if(status!=HandbookStatus.PROCESSING || result!=null) throw new IllegalStateException("result is immutable");
    result=Objects.requireNonNull(value);resultSchemaVersion=value.schemaVersion();rulesetVersion=value.rulesetVersion();
    markedArtifactAttempt=artifact.attempt();markedArtifactSize=artifact.size();markedArtifactSha256=artifact.sha256();
    status=HandbookStatus.SUCCESS;completedAt=now;updatedAt=now;errorCode=null;errorMessage=null;
  }
  public void failAttempt(String code,String message,boolean retryable,Instant now) {
    if(status!=HandbookStatus.PROCESSING) throw new IllegalStateException("inspection is not processing");
    boolean retry=retryable && attempts<MAX_ATTEMPTS;
    status=retry?HandbookStatus.PENDING:HandbookStatus.FAILED;errorCode=code;errorMessage=message;
    nextAttemptAt=retry?now.plusSeconds(30):null;completedAt=retry?null:now;updatedAt=now;
  }
  public void failUpload(String code,String message,Instant now) {
    if(originalAvailable || attempts!=0 || status!=HandbookStatus.PENDING) return;
    status=HandbookStatus.FAILED;errorCode=code;errorMessage=message;completedAt=now;updatedAt=now;
  }
  public UUID getId(){return id;}
  public Long getStudentId(){return studentId;}
  public String getOriginalFilename(){return originalFilename;}
  public long getFileSize(){return fileSize;}
  public String getOriginalSha256(){return originalSha256;}
  public boolean isOriginalAvailable(){return originalAvailable;}
  public HandbookStatus getStatus(){return status;}
  public int getAttempts(){return attempts;}
  public Instant getStartedAt(){return startedAt;}
  public Instant getCompletedAt(){return completedAt;}
  public Instant getCreatedAt(){return createdAt;}
  public Instant getUpdatedAt(){return updatedAt;}
  public Instant getUploadExpiresAt(){return uploadExpiresAt;}
  public String getErrorCode(){return errorCode;}
  public String getErrorMessage(){return errorMessage;}
  public HandbookResult getResult(){return result;}
  public HandbookMarkedArtifact getMarkedArtifact(){
    return markedArtifactAttempt==null?null:new HandbookMarkedArtifact(markedArtifactAttempt,markedArtifactSize,markedArtifactSha256);
  }
  public String getStorageDirectory(){return "handbooks/"+id;}
}
