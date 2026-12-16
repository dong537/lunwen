package cn.luwneshacha.platform.handbook;

import java.time.Instant;

public record HandbookInspectionView(String id,String studentId,String originalFilename,long fileSize,
    String sha256,HandbookStatus status,Instant createdAt,Instant startedAt,Instant completedAt,
    String errorCode,String errorMessage,HandbookResult result,boolean canDownloadOriginal,
    boolean canDownloadMarked) {
  public static HandbookInspectionView from(HandbookInspection item) {
    boolean canDownloadMarked=item.isOriginalAvailable() && item.getStatus()==HandbookStatus.SUCCESS && item.getResult()!=null;
    return new HandbookInspectionView(item.getId().toString(),item.getStudentId().toString(),item.getOriginalFilename(),
        item.getFileSize(),item.getOriginalSha256(),item.getStatus(),item.getCreatedAt(),item.getStartedAt(),
        item.getCompletedAt(),item.getErrorCode(),item.getErrorMessage(),item.getResult(),item.isOriginalAvailable(),canDownloadMarked);
  }
}
