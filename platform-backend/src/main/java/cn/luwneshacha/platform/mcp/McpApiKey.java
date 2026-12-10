package cn.luwneshacha.platform.mcp;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "mcp_api_key")
public class McpApiKey {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "user_id", nullable = false, updatable = false)
  private Long userId;

  @Column(nullable = false, length = 64)
  private String name;

  @Column(name = "api_key", nullable = false, unique = true, length = 64, updatable = false)
  private String apiKey;

  @Column(name = "last_used_at")
  private Instant lastUsedAt;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  protected McpApiKey() {}

  public McpApiKey(long userId, String name, String apiKey, Instant createdAt) {
    this.userId = userId;
    this.name = name;
    this.apiKey = apiKey;
    this.createdAt = createdAt;
  }

  @PrePersist
  void created() {
    if (createdAt == null) createdAt = Instant.now();
  }

  public Long getId() { return id; }
  public Long getUserId() { return userId; }
  public String getName() { return name; }
  public String getApiKey() { return apiKey; }
  public Instant getLastUsedAt() { return lastUsedAt; }
  public Instant getCreatedAt() { return createdAt; }

  public String keyPrefix() {
    if (apiKey == null) return "";
    return apiKey.substring(0, Math.min(12, apiKey.length()));
  }

  @Override
  public String toString() {
    return "McpApiKey[id=" + id + ", userId=" + userId + ", name=" + name + ", apiKey=[REDACTED]]";
  }
}
