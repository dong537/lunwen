package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.account.User;
import cn.luwneshacha.platform.account.UserRepository;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/mcp")
public class McpStreamableController {
  private static final int MAX_RPC_BODY_BYTES = 1024 * 1024;
  private static final String DEFAULT_PROTOCOL_VERSION = "2025-03-26";
  private static final Set<String> SUPPORTED_PROTOCOL_VERSIONS = Set.of(
      "2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");
  private static final String SERVER_NAME = "thesis-format-check-mcp";
  private static final String SERVER_VERSION = "1.0.0";

  private final ObjectMapper json;
  private final UserRepository users;
  private final McpPrompts prompts;
  private final McpToolRegistry tools;

  public McpStreamableController(
      ObjectMapper json,
      UserRepository users,
      McpPrompts prompts,
      McpToolRegistry tools) {
    this.json = json;
    this.users = users;
    this.prompts = prompts;
    this.tools = tools;
  }

  @PostMapping
  public ResponseEntity<String> handlePost(
      @AuthenticationPrincipal CurrentUser principal,
      HttpServletRequest request) throws IOException {
    User actor = requireActor(principal);
    byte[] rawBytes = request.getInputStream().readNBytes(MAX_RPC_BODY_BYTES + 1);
    if (rawBytes.length > MAX_RPC_BODY_BYTES) {
      return jsonResponse(HttpStatus.PAYLOAD_TOO_LARGE,
          rpcError(null, -32600, "请求体过大，单次 MCP JSON-RPC 请求不能超过 1MiB", null));
    }

    JsonNode payload;
    try {
      payload = json.readTree(new String(rawBytes, StandardCharsets.UTF_8));
    } catch (JsonProcessingException error) {
      return jsonResponse(HttpStatus.OK, rpcError(null, -32700, "JSON 解析失败", null));
    }

    if (payload == null || payload.isMissingNode()) {
      return jsonResponse(HttpStatus.OK, rpcError(null, -32600, "无效的 JSON-RPC 请求", null));
    }

    if (payload.isArray()) {
      if (payload.isEmpty()) {
        return jsonResponse(HttpStatus.OK, rpcError(null, -32600, "批处理请求数组不能为空", null));
      }
      List<Map<String, Object>> responses = new ArrayList<>();
      for (JsonNode item : payload) {
        Map<String, Object> result = dispatchSingle(actor, item);
        if (result != null) {
          responses.add(result);
        }
      }
      if (responses.isEmpty()) {
        return ResponseEntity.accepted().build();
      }
      return jsonResponse(HttpStatus.OK, responses);
    }

    if (!payload.isObject()) {
      return jsonResponse(HttpStatus.OK, rpcError(null, -32600, "无效的 JSON-RPC 请求对象", null));
    }

    Map<String, Object> single = dispatchSingle(actor, payload);
    if (single == null) {
      return ResponseEntity.accepted().build();
    }
    return jsonResponse(HttpStatus.OK, single);
  }

  @GetMapping
  public ResponseEntity<Void> handleGet() {
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
        .header(HttpHeaders.ALLOW, "POST")
        .build();
  }

  @DeleteMapping
  public ResponseEntity<Void> handleDelete() {
    return ResponseEntity.noContent().build();
  }

  private Map<String, Object> dispatchSingle(User actor, JsonNode node) {
    if (node == null || !node.isObject()) {
      return rpcError(null, -32600, "无效的 JSON-RPC 请求项", null);
    }

    boolean hasId = node.has("id") && !node.get("id").isNull();
    Object id = hasId ? json.convertValue(node.get("id"), Object.class) : null;
    if (node.has("id") && node.get("id").isNull()) {
      return rpcError(null, -32600, "JSON-RPC id 不能为 null", null);
    }

    String jsonrpc = node.path("jsonrpc").asText("");
    if (!"2.0".equals(jsonrpc)) {
      return rpcError(id, -32600, "仅支持 jsonrpc 2.0", null);
    }

    JsonNode methodNode = node.get("method");
    if (methodNode == null || !methodNode.isTextual() || methodNode.asText().isBlank()) {
      return rpcError(id, -32600, "缺少有效的 method 字段", null);
    }
    String method = methodNode.asText();
    JsonNode params = node.has("params") ? node.get("params") : JsonNodeFactory.instance.objectNode();

    if (!hasId) {
      if (method.startsWith("notifications/")) {
        return null;
      }
      return null;
    }

    if (!params.isObject() && !params.isNull() && !params.isMissingNode()) {
      return rpcError(id, -32602, "params 必须为 JSON 对象", null);
    }
    JsonNode safeParams = params.isObject() ? params : JsonNodeFactory.instance.objectNode();

    try {
      Object result = switch (method) {
        case "initialize" -> handleInitialize(actor, safeParams);
        case "ping" -> Map.of();
        case "tools/list" -> Map.of("tools", tools.listToolsFor(actor));
        case "tools/call" -> handleToolCall(actor, safeParams);
        default -> throw new RpcMethodNotFoundException("不支持的 MCP 方法：" + method);
      };
      return rpcSuccess(id, result);
    } catch (RpcMethodNotFoundException missing) {
      return rpcError(id, -32601, missing.getMessage(), null);
    } catch (RpcInvalidParamsException invalid) {
      return rpcError(id, -32602, invalid.getMessage(), null);
    }
  }

  private Map<String, Object> handleInitialize(User actor, JsonNode params) {
    String requestedVersion = params.path("protocolVersion").asText("");
    String negotiated = SUPPORTED_PROTOCOL_VERSIONS.contains(requestedVersion)
        ? requestedVersion
        : DEFAULT_PROTOCOL_VERSION;
    String instructions = McpAccessPolicy.isSupervisor(actor)
        ? prompts.supervisorInstruction()
        : prompts.studentInstruction();

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("protocolVersion", negotiated);
    result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
    result.put("serverInfo", Map.of("name", SERVER_NAME, "version", SERVER_VERSION));
    result.put("instructions", instructions);
    return result;
  }

  private Map<String, Object> handleToolCall(User actor, JsonNode params) {
    JsonNode nameNode = params.get("name");
    if (nameNode == null || !nameNode.isTextual() || nameNode.asText().isBlank()) {
      throw new RpcInvalidParamsException("缺少必填参数 name");
    }
    String toolName = nameNode.asText().trim();

    JsonNode argsNode = params.get("arguments");
    if (argsNode != null && !argsNode.isNull() && !argsNode.isObject()) {
      throw new RpcInvalidParamsException("arguments 必须为 JSON 对象");
    }
    JsonNode arguments = (argsNode != null && argsNode.isObject())
        ? argsNode
        : JsonNodeFactory.instance.objectNode();

    McpToolRegistry.CallResult callResult;
    try {
      callResult = tools.callTool(actor, toolName, arguments);
    } catch (RpcInvalidParamsException | RpcMethodNotFoundException rpcError) {
      throw rpcError;
    }

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("content", callResult.content());
    if (callResult.structuredContent() != null) {
      payload.put("structuredContent", callResult.structuredContent());
    }
    payload.put("isError", callResult.isError());
    return payload;
  }

  private User requireActor(CurrentUser principal) {
    if (principal == null) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "请提供有效的 Bearer API Key");
    }
    User user = users.findById(principal.id()).orElse(null);
    return McpAccessPolicy.requireEligibleUser(user);
  }

  private ResponseEntity<String> jsonResponse(HttpStatus status, Object body) throws JsonProcessingException {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_JSON)
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(json.writeValueAsString(body));
  }

  private static Map<String, Object> rpcSuccess(Object id, Object result) {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("jsonrpc", "2.0");
    map.put("id", id);
    map.put("result", result);
    return map;
  }

  private static Map<String, Object> rpcError(Object id, int code, String message, Object data) {
    Map<String, Object> error = new LinkedHashMap<>();
    error.put("code", code);
    error.put("message", message);
    if (data != null) {
      error.put("data", data);
    }
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("jsonrpc", "2.0");
    map.put("id", id);
    map.put("error", error);
    return map;
  }

  static final class RpcInvalidParamsException extends RuntimeException {
    RpcInvalidParamsException(String message) { super(message); }
  }

  static final class RpcMethodNotFoundException extends RuntimeException {
    RpcMethodNotFoundException(String message) { super(message); }
  }
}
