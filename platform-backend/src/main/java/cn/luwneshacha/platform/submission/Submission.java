package cn.luwneshacha.platform.submission;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity @Table(name = "submission")
public class Submission {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
  @Column(nullable = false) private Long studentId;
  @Column(nullable = false, length = 255) private String originalFilename;
  @Column(nullable = false) private long fileSize;
  @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16) private SubmissionStatus status;
  @Column(nullable = false, unique = true, length = 255) private String storageDir;
  @Column(nullable = false) private int problemCount;
  @Column(nullable = false) private boolean reportAvailable;
  @Column(name = "teacher_approved_at") private Instant teacherApprovedAt;
  @Column(name = "teacher_approved_by") private Long teacherApprovedBy;
  @Enumerated(EnumType.STRING) @Column(name = "rule_index_status", nullable = false, length = 16)
  private RuleIndexStatus ruleIndexStatus = RuleIndexStatus.PENDING;
  @Column(name = "rule_index_attempts", nullable = false) private int ruleIndexAttempts;
  @Column(name = "rule_index_next_retry_at") private Instant ruleIndexNextRetryAt;
  @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb") private Map<String, Integer> byScope;
  @Column(length = 500) private String errorMessage;
  @Column(nullable = false) private int attempts;
  private Instant startedAt;
  private Instant finishedAt;
  @Column(nullable = false) private Instant createdAt;
  @Column(nullable = false) private Instant updatedAt;
  protected Submission() {}
  public Submission(long studentId, String filename, long size, String directory, Instant now) {
    this.studentId = studentId; originalFilename = filename; fileSize = size; storageDir = directory;
    status = SubmissionStatus.PENDING; createdAt = now; updatedAt = now;
  }
  public void reserveUploadUntil(Instant deadline) { updatedAt = deadline; }
  public boolean isUploadReserved(Instant now) {
    return status == SubmissionStatus.PENDING && attempts == 0 && updatedAt.isAfter(now);
  }
  public Long getId() { return id; }
  public Long getStudentId() { return studentId; }
  public String getOriginalFilename() { return originalFilename; }
  public long getFileSize() { return fileSize; }
  public SubmissionStatus getStatus() { return status; }
  public String getStorageDir() { return storageDir; }
  public int getProblemCount() { return problemCount; }
  public boolean isReportAvailable() { return reportAvailable; }
  public Instant getTeacherApprovedAt() { return teacherApprovedAt; }
  public Long getTeacherApprovedBy() { return teacherApprovedBy; }
  public RuleIndexStatus getRuleIndexStatus() { return ruleIndexStatus; }
  public int getRuleIndexAttempts() { return ruleIndexAttempts; }
  public Instant getRuleIndexNextRetryAt() { return ruleIndexNextRetryAt; }
  public Map<String,Integer> getByScope() { return byScope; }
  public String getErrorMessage() { return errorMessage; }
  public int getAttempts() { return attempts; }
  public Instant getStartedAt() { return startedAt; }
  public Instant getFinishedAt() { return finishedAt; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getUpdatedAt() { return updatedAt; }
  public void approveBy(long teacherId, Instant at) {
    if (teacherApprovedAt == null) {
      teacherApprovedAt = at.truncatedTo(ChronoUnit.MICROS);
      teacherApprovedBy = teacherId;
    }
  }
  public void revokeTeacherApproval() {
    teacherApprovedAt = null;
    teacherApprovedBy = null;
  }
}
