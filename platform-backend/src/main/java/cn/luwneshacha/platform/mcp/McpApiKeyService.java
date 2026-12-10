package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.account.User;
import cn.luwneshacha.platform.account.UserRepository;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class McpApiKeyService {
  public static final int MAX_KEYS_PER_USER = 10;
  private static final String KEY_PREFIX = "tpk_";
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

  private final McpApiKeyRepository keys;
  private final UserRepository users;

  public McpApiKeyService(McpApiKeyRepository keys, UserRepository users) {
    this.keys = keys;
    this.users = users;
  }

  public record McpApiKeyView(
      String id,
      String name,
      String apiKey,
      String keyPrefix,
      Instant createdAt,
      Instant lastUsedAt) {
    static McpApiKeyView from(McpApiKey entity) {
      return new McpApiKeyView(
          entity.getId().toString(),
          entity.getName(),
          entity.getApiKey(),
          entity.keyPrefix(),
          entity.getCreatedAt(),
          entity.getLastUsedAt());
    }

    @Override
    public String toString() {
      return "McpApiKeyView[id=" + id + ", name=" + name + ", apiKey=[REDACTED], keyPrefix=" + keyPrefix
          + ", createdAt=" + createdAt + ", lastUsedAt=" + lastUsedAt + "]";
    }
  }

  @Transactional(readOnly = true)
  public List<McpApiKeyView> list(CurrentUser current) {
    User actor = requireActor(current, false);
    return keys.findByUserIdOrderByCreatedAtDescIdDesc(actor.getId()).stream()
        .map(McpApiKeyView::from)
        .toList();
  }

  @Transactional
  public McpApiKeyView create(CurrentUser current, String rawName) {
    User actor = requireActor(current, true);
    String name = normalizeName(rawName);
    if (keys.countByUserId(actor.getId()) >= MAX_KEYS_PER_USER) {
      throw new ApiException(HttpStatus.CONFLICT, "API_KEY_LIMIT_EXCEEDED",
          "每个账号最多创建 " + MAX_KEYS_PER_USER + " 个 API Key，请先删除不再使用的密钥");
    }
    String token = generateKey();
    McpApiKey saved = keys.saveAndFlush(new McpApiKey(actor.getId(), name, token, Instant.now()));
    return McpApiKeyView.from(saved);
  }

  @Transactional
  public void delete(CurrentUser current, long keyId) {
    User actor = requireActor(current, false);
    if (keys.deleteByIdAndUserId(keyId, actor.getId()) == 0) {
      throw new ApiException(HttpStatus.NOT_FOUND, "API_KEY_NOT_FOUND", "API Key 不存在");
    }
  }

  private User requireActor(CurrentUser current, boolean lock) {
    if (current == null) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请先登录");
    }
    User user = (lock ? users.findByIdForUpdate(current.id()) : users.findById(current.id()))
        .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请先登录"));
    return McpAccessPolicy.requireEligibleUser(user);
  }

  private static String normalizeName(String rawName) {
    String name = rawName == null ? "" : rawName.replaceAll("[\\p{Cntrl}]", "").strip();
    if (name.isEmpty()) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "请填写密钥名称");
    }
    if (name.length() > 64) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "密钥名称不能超过64个字符");
    }
    return name;
  }

  private static String generateKey() {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    return KEY_PREFIX + URL_ENCODER.encodeToString(bytes);
  }
}
