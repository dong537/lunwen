package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.account.User;
import cn.luwneshacha.platform.account.UserRepository;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.auth.SecurityResponses;
import cn.luwneshacha.platform.common.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Authenticates stateless /api/mcp requests strictly via Authorization Bearer API keys. */
final class McpApiKeyAuthFilter extends OncePerRequestFilter {
  private static final Duration LAST_USED_THROTTLE = Duration.ofSeconds(60);

  private final McpApiKeyRepository keys;
  private final UserRepository users;
  private final SecurityResponses responses;

  McpApiKeyAuthFilter(McpApiKeyRepository keys, UserRepository users, SecurityResponses responses) {
    this.keys = keys;
    this.users = users;
    this.responses = responses;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    String token = extractBearerToken(request.getHeader(HttpHeaders.AUTHORIZATION));
    if (token == null) {
      unauthorized(response, "INVALID_API_KEY", "请提供有效的 Bearer API Key");
      return;
    }

    McpApiKey key = keys.findByApiKey(token).orElse(null);
    if (key == null) {
      unauthorized(response, "INVALID_API_KEY", "API Key 无效或已失效");
      return;
    }

    User user = users.findById(key.getUserId()).orElse(null);
    if (user == null) {
      unauthorized(response, "INVALID_API_KEY", "API Key 对应账号不存在");
      return;
    }

    try {
      McpAccessPolicy.requireEligibleUser(user);
    } catch (ApiException error) {
      if (error.status().value() == 401) {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"mcp\"");
      }
      responses.write(response, error.status().value(), error.code(), error.getMessage());
      return;
    }

    Instant now = Instant.now();
    if (key.getLastUsedAt() == null || Duration.between(key.getLastUsedAt(), now).compareTo(LAST_USED_THROTTLE) >= 0) {
      keys.touchLastUsedAt(key.getId(), now);
    }

    var auth = UsernamePasswordAuthenticationToken.authenticated(
        CurrentUser.from(user),
        null,
        AuthorityUtils.createAuthorityList("ROLE_" + user.getRole().name()));
    SecurityContextHolder.getContext().setAuthentication(auth);
    try {
      chain.doFilter(request, response);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  private void unauthorized(HttpServletResponse response, String code, String message) throws IOException {
    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"mcp\"");
    responses.write(response, 401, code, message);
  }

  private static String extractBearerToken(String header) {
    if (header == null) return null;
    String trimmed = header.trim();
    if (trimmed.length() < 8) return null;
    if (!trimmed.substring(0, 7).toLowerCase(Locale.ROOT).equals("bearer ")) return null;
    String token = trimmed.substring(7).trim();
    return token.isEmpty() || token.length() > 128 ? null : token;
  }
}
