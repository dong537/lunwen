package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.account.User;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

public interface McpToolRegistry {
  List<Map<String, Object>> listToolsFor(User actor);

  CallResult callTool(User actor, String toolName, JsonNode arguments);

  record CallResult(
      List<Map<String, Object>> content,
      Object structuredContent,
      boolean isError) {
    public static CallResult ok(String text, Object structuredContent) {
      return new CallResult(List.of(Map.of("type", "text", "text", text)), structuredContent, false);
    }

    public static CallResult error(String text, Object structuredContent) {
      return new CallResult(List.of(Map.of("type", "text", "text", text)), structuredContent, true);
    }
  }
}
