package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/mcp-keys")
public class McpApiKeyController {
  private final McpApiKeyService service;

  public McpApiKeyController(McpApiKeyService service) {
    this.service = service;
  }

  @GetMapping
  public ResponseEntity<ApiResponse<List<McpApiKeyService.McpApiKeyView>>> list(
      @AuthenticationPrincipal CurrentUser user) {
    return ResponseEntity.ok()
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(ApiResponse.ok(service.list(user)));
  }

  @PostMapping
  public ResponseEntity<ApiResponse<McpApiKeyService.McpApiKeyView>> create(
      @AuthenticationPrincipal CurrentUser user,
      @Valid @RequestBody CreateKeyRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(ApiResponse.ok(service.create(user, request.name())));
  }

  @DeleteMapping("/{id}")
  public ApiResponse<Void> delete(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
    service.delete(user, id);
    return ApiResponse.ok(null);
  }

  public record CreateKeyRequest(
      @NotBlank(message = "请填写密钥名称")
      @Size(max = 64, message = "密钥名称不能超过64个字符")
      String name) {}
}
