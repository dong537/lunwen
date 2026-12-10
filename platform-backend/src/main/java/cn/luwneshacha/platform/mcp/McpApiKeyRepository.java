package cn.luwneshacha.platform.mcp;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface McpApiKeyRepository extends JpaRepository<McpApiKey, Long> {
  List<McpApiKey> findByUserIdOrderByCreatedAtDescIdDesc(long userId);

  Optional<McpApiKey> findByApiKey(String apiKey);

  long countByUserId(long userId);

  @Modifying
  int deleteByIdAndUserId(long id, long userId);

  @Modifying
  int deleteByUserId(long userId);

  @Modifying
  @Transactional
  @Query("update McpApiKey k set k.lastUsedAt = :now where k.id = :id")
  int touchLastUsedAt(@Param("id") long id, @Param("now") Instant now);
}
