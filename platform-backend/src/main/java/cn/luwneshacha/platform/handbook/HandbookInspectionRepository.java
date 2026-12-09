package cn.luwneshacha.platform.handbook;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface HandbookInspectionRepository extends JpaRepository<HandbookInspection,UUID> {
  boolean existsByStudentId(long studentId);
  Page<HandbookInspection> findByStudentIdOrderByCreatedAtDescIdDesc(long studentId,Pageable page);
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select h from HandbookInspection h where h.id=:id")
  Optional<HandbookInspection> findByIdForUpdate(@Param("id") UUID id);
  @Query("select h.id from HandbookInspection h where h.originalAvailable=true and h.attempts<3 and ((h.status=cn.luwneshacha.platform.handbook.HandbookStatus.PENDING and h.nextAttemptAt<=:now) or (h.status=cn.luwneshacha.platform.handbook.HandbookStatus.PROCESSING and h.startedAt<:cutoff)) order by h.createdAt,h.id")
  List<UUID> candidates(@Param("now") Instant now,@Param("cutoff") Instant cutoff,Pageable limit);
  @Query("select h.id from HandbookInspection h where (h.status=cn.luwneshacha.platform.handbook.HandbookStatus.PROCESSING and h.attempts>=3 and h.startedAt<:cutoff) or (h.status=cn.luwneshacha.platform.handbook.HandbookStatus.PENDING and h.originalAvailable=false and h.uploadExpiresAt<:now) order by h.createdAt,h.id")
  List<UUID> expired(@Param("now") Instant now,@Param("cutoff") Instant cutoff,Pageable limit);
}
