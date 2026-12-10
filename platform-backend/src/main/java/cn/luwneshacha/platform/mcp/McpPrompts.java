package cn.luwneshacha.platform.mcp;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

/** Single source of truth for all MCP instructions, tool metadata, hints, and user-facing error prompts. */
@Component
public final class McpPrompts {
  private static final String RESOURCE_PATH = "mcp-prompts.yml";
  private static final List<String> REQUIRED_TOOLS = List.of(
      "create_thesis_upload",
      "complete_thesis_upload",
      "list_my_submissions",
      "list_guided_students",
      "list_student_submissions",
      "list_college_majors",
      "create_guided_student",
      "get_submission_detail",
      "get_submission_download_url");

  private final String studentInstruction;
  private final String supervisorInstruction;
  private final Map<String, ToolPrompt> tools;
  private final String uploadNextStepTemplate;
  private final String completeNextStepTemplate;
  private final String downloadNextStepTemplate;
  private final DownloadUnavailable downloadUnavailable;
  private final StatusLabels statusLabels;
  private final ErrorPrompts errors;
  private final ValidationPrompts validation;

  public record ToolPrompt(String title, String description, Map<String, String> params) {
    public String param(String name) {
      String value = params.get(name);
      if (value == null || value.isBlank()) {
        throw new IllegalStateException("Missing MCP prompt param description: " + name);
      }
      return value;
    }
  }

  public record DownloadUnavailable(
      String uploadReserved,
      String failed,
      String markedNotReady,
      String reportNotReady,
      String reportNotAvailable) {}

  public record StatusLabels(
      String uploadReserved,
      String pending,
      String processing,
      String success,
      String failed) {}

  public record ErrorPrompts(
      String collegeUnassigned,
      String studentUsernameExists,
      String studentNotOwned,
      String submissionForbidden,
      String toolRoleForbidden,
      String unknownTool,
      String uploadNotFound,
      String uploadExpired,
      String uploadSizeMismatch,
      String uploadTypeMismatch) {}

  public record ValidationPrompts(
      String missingArg,
      String argMustBeString,
      String argMustBeInteger,
      String invalidSubmissionId,
      String invalidStudentId,
      String invalidFileSize,
      String invalidGrade,
      String invalidKind) {
    public String missingArg(String field) { return missingArg.replace("{field}", field); }
    public String argMustBeString(String field) { return argMustBeString.replace("{field}", field); }
    public String argMustBeInteger(String field) { return argMustBeInteger.replace("{field}", field); }
  }

  public McpPrompts() {
    Map<String, Object> root = loadYaml();
    Map<String, Object> instructions = requiredMap(root, "instructions");
    this.studentInstruction = requiredText(instructions, "student");
    this.supervisorInstruction = requiredText(instructions, "supervisor");

    Map<String, Object> rawTools = requiredMap(root, "tools");
    Map<String, ToolPrompt> loadedTools = new LinkedHashMap<>();
    for (String toolName : REQUIRED_TOOLS) {
      Map<String, Object> entry = requiredMap(rawTools, toolName);
      String title = requiredText(entry, "title");
      String description = requiredText(entry, "description");
      Map<String, Object> rawParams = requiredMapAllowEmpty(entry, "params");
      Map<String, String> params = new LinkedHashMap<>();
      for (Map.Entry<String, Object> param : rawParams.entrySet()) {
        String key = String.valueOf(param.getKey());
        String val = param.getValue() == null ? "" : String.valueOf(param.getValue()).strip();
        if (val.isEmpty()) {
          throw new IllegalStateException("Blank parameter prompt for tool " + toolName + "." + key);
        }
        params.put(key, val);
      }
      loadedTools.put(toolName, new ToolPrompt(title, description, Collections.unmodifiableMap(params)));
    }
    this.tools = Collections.unmodifiableMap(loadedTools);

    Map<String, Object> hints = requiredMap(root, "hints");
    this.uploadNextStepTemplate = requiredText(hints, "uploadNextStep");
    this.completeNextStepTemplate = requiredText(hints, "completeNextStep");
    this.downloadNextStepTemplate = requiredText(hints, "downloadNextStep");

    Map<String, Object> unavailable = requiredMap(hints, "downloadUnavailable");
    this.downloadUnavailable = new DownloadUnavailable(
        requiredText(unavailable, "uploadReserved"),
        requiredText(unavailable, "failed"),
        requiredText(unavailable, "markedNotReady"),
        requiredText(unavailable, "reportNotReady"),
        requiredText(unavailable, "reportNotAvailable"));

    Map<String, Object> labels = requiredMap(hints, "statusLabels");
    this.statusLabels = new StatusLabels(
        requiredText(labels, "uploadReserved"),
        requiredText(labels, "pending"),
        requiredText(labels, "processing"),
        requiredText(labels, "success"),
        requiredText(labels, "failed"));

    Map<String, Object> errorMap = requiredMap(hints, "errors");
    this.errors = new ErrorPrompts(
        requiredText(errorMap, "collegeUnassigned"),
        requiredText(errorMap, "studentUsernameExists"),
        requiredText(errorMap, "studentNotOwned"),
        requiredText(errorMap, "submissionForbidden"),
        requiredText(errorMap, "toolRoleForbidden"),
        requiredText(errorMap, "unknownTool"),
        requiredText(errorMap, "uploadNotFound"),
        requiredText(errorMap, "uploadExpired"),
        requiredText(errorMap, "uploadSizeMismatch"),
        requiredText(errorMap, "uploadTypeMismatch"));

    Map<String, Object> validationMap = requiredMap(hints, "validation");
    this.validation = new ValidationPrompts(
        requiredText(validationMap, "missingArg"),
        requiredText(validationMap, "argMustBeString"),
        requiredText(validationMap, "argMustBeInteger"),
        requiredText(validationMap, "invalidSubmissionId"),
        requiredText(validationMap, "invalidStudentId"),
        requiredText(validationMap, "invalidFileSize"),
        requiredText(validationMap, "invalidGrade"),
        requiredText(validationMap, "invalidKind"));
  }

  public String studentInstruction() { return studentInstruction; }
  public String supervisorInstruction() { return supervisorInstruction; }

  public ToolPrompt tool(String toolName) {
    ToolPrompt prompt = tools.get(toolName);
    if (prompt == null) {
      throw new IllegalStateException("Missing MCP prompt definition for tool: " + toolName);
    }
    return prompt;
  }

  public Map<String, ToolPrompt> allTools() { return tools; }

  public String uploadNextStep(String contentType, String uploadUrl, String submissionId, long fileSize) {
    return uploadNextStepTemplate
        .replace("{contentType}", contentType)
        .replace("{uploadUrl}", uploadUrl)
        .replace("{submissionId}", submissionId)
        .replace("{fileSize}", Long.toString(fileSize));
  }

  public String completeNextStep(String submissionId) {
    return completeNextStepTemplate.replace("{submissionId}", submissionId);
  }

  public String downloadNextStep(String downloadUrl, String recommendedFilename) {
    return downloadNextStepTemplate
        .replace("{downloadUrl}", downloadUrl)
        .replace("{recommendedFilename}", recommendedFilename);
  }

  public DownloadUnavailable downloadUnavailable() { return downloadUnavailable; }
  public StatusLabels statusLabels() { return statusLabels; }
  public ErrorPrompts errors() { return errors; }
  public ValidationPrompts validation() { return validation; }

  public String toolRoleForbidden(String toolName) {
    return errors.toolRoleForbidden().replace("{toolName}", toolName);
  }

  public String unknownTool(String toolName) {
    return errors.unknownTool().replace("{toolName}", toolName);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> loadYaml() {
    ClassPathResource resource = new ClassPathResource(RESOURCE_PATH);
    try (InputStream input = resource.getInputStream()) {
      String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
      Object loaded = new Yaml().load(text);
      if (!(loaded instanceof Map<?, ?> map)) {
        throw new IllegalStateException(RESOURCE_PATH + " root must be a YAML mapping");
      }
      return (Map<String, Object>) map;
    } catch (IOException error) {
      throw new IllegalStateException("Failed to load " + RESOURCE_PATH, error);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> requiredMap(Map<String, Object> parent, String key) {
    Object value = parent.get(key);
    if (!(value instanceof Map<?, ?> map) || map.isEmpty()) {
      throw new IllegalStateException("Missing or empty section '" + key + "' in " + RESOURCE_PATH);
    }
    return (Map<String, Object>) map;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> requiredMapAllowEmpty(Map<String, Object> parent, String key) {
    Object value = parent.get(key);
    if (value == null) return Map.of();
    if (!(value instanceof Map<?, ?> map)) {
      throw new IllegalStateException("Section '" + key + "' must be a mapping in " + RESOURCE_PATH);
    }
    return (Map<String, Object>) map;
  }

  private static String requiredText(Map<String, Object> parent, String key) {
    Object value = parent.get(key);
    if (value == null) {
      throw new IllegalStateException("Missing key '" + key + "' in " + RESOURCE_PATH);
    }
    String text = String.valueOf(value).strip();
    if (text.isEmpty()) {
      throw new IllegalStateException("Blank key '" + key + "' in " + RESOURCE_PATH);
    }
    return text;
  }
}
