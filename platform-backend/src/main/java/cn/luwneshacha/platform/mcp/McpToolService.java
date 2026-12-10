package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.account.College;
import cn.luwneshacha.platform.account.MajorService;
import cn.luwneshacha.platform.account.Role;
import cn.luwneshacha.platform.account.User;
import cn.luwneshacha.platform.account.UserService;
import cn.luwneshacha.platform.account.UserView;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiException;
import cn.luwneshacha.platform.common.PageResponse;
import cn.luwneshacha.platform.submission.SubmissionService;
import cn.luwneshacha.platform.submission.SubmissionStatus;
import cn.luwneshacha.platform.submission.SubmissionView;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class McpToolService implements McpToolRegistry {
  private static final Set<String> STUDENT_TOOLS = Set.of(
      "create_thesis_upload",
      "complete_thesis_upload",
      "list_my_submissions",
      "get_submission_detail",
      "get_submission_download_url");

  private static final Set<String> SUPERVISOR_TOOLS = Set.of(
      "list_guided_students",
      "list_student_submissions",
      "list_college_majors",
      "create_guided_student",
      "get_submission_detail",
      "get_submission_download_url");

  private static final Set<String> ALL_TOOLS = Set.of(
      "create_thesis_upload",
      "complete_thesis_upload",
      "list_my_submissions",
      "list_guided_students",
      "list_student_submissions",
      "list_college_majors",
      "create_guided_student",
      "get_submission_detail",
      "get_submission_download_url");

  private final SubmissionService submissions;
  private final UserService users;
  private final MajorService majors;
  private final McpPrompts prompts;
  private final ObjectMapper json;

  public McpToolService(
      SubmissionService submissions,
      UserService users,
      MajorService majors,
      McpPrompts prompts,
      ObjectMapper json) {
    this.submissions = submissions;
    this.users = users;
    this.majors = majors;
    this.prompts = prompts;
    this.json = json;
  }

  @Override
  public List<Map<String, Object>> listToolsFor(User actor) {
    McpAccessPolicy.requireEligibleUser(actor);
    if (actor.getRole() == Role.STUDENT) {
      return List.of(
          toolDescriptor("create_thesis_upload", schemaCreateThesisUpload()),
          toolDescriptor("complete_thesis_upload", schemaCompleteThesisUpload()),
          toolDescriptor("list_my_submissions", schemaListMySubmissions()),
          toolDescriptor("get_submission_detail", schemaSubmissionIdOnly("get_submission_detail")),
          toolDescriptor("get_submission_download_url", schemaDownloadUrl()));
    }
    if (McpAccessPolicy.isSupervisor(actor)) {
      return List.of(
          toolDescriptor("list_guided_students", schemaListGuidedStudents()),
          toolDescriptor("list_student_submissions", schemaListStudentSubmissions()),
          toolDescriptor("get_submission_detail", schemaSubmissionIdOnly("get_submission_detail")),
          toolDescriptor("get_submission_download_url", schemaDownloadUrl()),
          toolDescriptor("list_college_majors", schemaNoArgs()),
          toolDescriptor("create_guided_student", schemaCreateGuidedStudent()));
    }
    return List.of();
  }

  @Override
  public CallResult callTool(User actor, String toolName, JsonNode arguments) {
    McpAccessPolicy.requireEligibleUser(actor);
    if (!ALL_TOOLS.contains(toolName)) {
      throw new McpStreamableController.RpcMethodNotFoundException(prompts.unknownTool(toolName));
    }
    boolean allowed = actor.getRole() == Role.STUDENT
        ? STUDENT_TOOLS.contains(toolName)
        : McpAccessPolicy.isSupervisor(actor) && SUPERVISOR_TOOLS.contains(toolName);
    if (!allowed) {
      return errorResult("MCP_TOOL_FORBIDDEN", prompts.toolRoleForbidden(toolName));
    }

    CurrentUser current = CurrentUser.from(actor);
    try {
      Map<String, Object> result = switch (toolName) {
        case "create_thesis_upload" -> createThesisUpload(current, arguments);
        case "complete_thesis_upload" -> completeThesisUpload(current, arguments);
        case "list_my_submissions" -> listMySubmissions(current, arguments);
        case "list_guided_students" -> listGuidedStudents(current, arguments);
        case "list_student_submissions" -> listStudentSubmissions(current, arguments);
        case "list_college_majors" -> listCollegeMajors(actor, current);
        case "create_guided_student" -> createGuidedStudent(current, arguments);
        case "get_submission_detail" -> getSubmissionDetail(current, arguments);
        case "get_submission_download_url" -> getSubmissionDownloadUrl(current, arguments);
        default -> throw new McpStreamableController.RpcMethodNotFoundException(prompts.unknownTool(toolName));
      };
      return okResult(result);
    } catch (ApiException error) {
      return errorResult(error.code(), mapDomainErrorMessage(toolName, error));
    }
  }

  private Map<String, Object> createThesisUpload(CurrentUser current, JsonNode args) {
    String filename = requiredString(args, "filename");
    long fileSize = requiredIntegralLong(args, "fileSize", prompts.validation().invalidFileSize());
    SubmissionService.UploadTicket ticket = submissions.createMcpUpload(current, filename, fileSize);
    String contentType = ticket.headers().getOrDefault("Content-Type", SubmissionService.DOCX);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("submissionId", ticket.submissionId());
    out.put("uploadUrl", ticket.url());
    out.put("method", ticket.method());
    out.put("requiredHeaders", ticket.headers());
    out.put("expiresAt", ticket.expiresAt());
    out.put("nextStepHint", prompts.uploadNextStep(contentType, ticket.url(), ticket.submissionId(), fileSize));
    return out;
  }

  private Map<String, Object> completeThesisUpload(CurrentUser current, JsonNode args) {
    long submissionId = requiredId(args, "submissionId", prompts.validation().invalidSubmissionId());
    SubmissionView view = submissions.completeMcpUpload(current, submissionId);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("submissionId", view.id());
    out.put("submissionNumber", view.submissionNumber());
    out.put("originalFilename", view.originalFilename());
    out.put("fileSize", view.fileSize());
    out.put("status", view.status().name());
    out.put("statusLabel", statusLabel(view));
    out.put("uploadReserved", view.uploadReserved());
    out.put("createdAt", view.createdAt());
    out.put("nextStepHint", prompts.completeNextStep(view.id()));
    return out;
  }

  private Map<String, Object> listMySubmissions(CurrentUser current, JsonNode args) {
    int page = optionalInt(args, "page", 1);
    int size = optionalInt(args, "size", 20);
    PageResponse<SubmissionView> result = submissions.mine(current, page, size);
    return toSubmissionPage(result);
  }

  private Map<String, Object> listGuidedStudents(CurrentUser current, JsonNode args) {
    String query = optionalString(args, "query", "");
    int page = optionalInt(args, "page", 1);
    int size = optionalInt(args, "size", 20);
    PageResponse<SubmissionService.StudentSummary> result = submissions.students(current, query, page, size);
    List<Map<String, Object>> items = new ArrayList<>(result.items().size());
    for (SubmissionService.StudentSummary row : result.items()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("studentId", row.id());
      item.put("username", row.username());
      item.put("name", row.name());
      item.put("major", row.major());
      item.put("grade", row.grade());
      item.put("successSubmissionCount", row.submissionCount());
      item.put("lastSuccessSubmittedAt", row.lastSubmittedAt());
      item.put("latestProblemCount", row.latestProblemCount());
      items.add(item);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("items", items);
    out.put("total", result.total());
    out.put("page", result.page());
    out.put("size", result.size());
    return out;
  }

  private Map<String, Object> listStudentSubmissions(CurrentUser current, JsonNode args) {
    long studentId = requiredId(args, "studentId", prompts.validation().invalidStudentId());
    int page = optionalInt(args, "page", 1);
    int size = optionalInt(args, "size", 20);
    UserView student = submissions.student(current, studentId);
    PageResponse<SubmissionView> history = submissions.studentSubmissions(current, studentId, page, size);

    Map<String, Object> studentInfo = new LinkedHashMap<>();
    studentInfo.put("studentId", student.id());
    studentInfo.put("username", student.username());
    studentInfo.put("name", student.name());
    studentInfo.put("major", student.major());
    studentInfo.put("grade", student.grade());

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("student", studentInfo);
    out.put("submissions", toSubmissionPage(history));
    return out;
  }

  private Map<String, Object> listCollegeMajors(User actor, CurrentUser current) {
    List<MajorService.MajorView> list = majors.teacherMajors(current);
    String collegeCode = actor.getCollegeCode();
    String collegeName = collegeCode == null ? null : College.valueOf(collegeCode).displayName();
    List<Map<String, Object>> items = new ArrayList<>(list.size());
    for (MajorService.MajorView major : list) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("id", major.id());
      entry.put("name", major.name());
      items.add(entry);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("collegeCode", collegeCode);
    out.put("collegeName", collegeName);
    out.put("majors", items);
    return out;
  }

  private Map<String, Object> createGuidedStudent(CurrentUser current, JsonNode args) {
    String username = requiredString(args, "username");
    String name = requiredString(args, "name");
    int grade = requiredInt(args, "grade", prompts.validation().invalidGrade());
    String major = optionalString(args, "major", null);
    if (major != null && major.isBlank()) {
      major = null;
    }
    UserView created = users.createStudent(current, new UserService.CreateStudent(username, name, major, grade));

    Map<String, Object> studentInfo = new LinkedHashMap<>();
    studentInfo.put("studentId", created.id());
    studentInfo.put("username", created.username());
    studentInfo.put("name", created.name());
    studentInfo.put("role", created.role().name());
    studentInfo.put("major", created.major());
    studentInfo.put("grade", created.grade());
    studentInfo.put("collegeCode", created.collegeCode());
    studentInfo.put("collegeName", created.collegeName());
    studentInfo.put("teacherId", created.teacherId());
    studentInfo.put("teacherName", created.teacherName());
    studentInfo.put("mustChangePassword", created.mustChangePassword());

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("student", studentInfo);
    return out;
  }

  private Map<String, Object> getSubmissionDetail(CurrentUser current, JsonNode args) {
    long submissionId = requiredId(args, "submissionId", prompts.validation().invalidSubmissionId());
    SubmissionView view = submissions.detail(current, submissionId);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("submissionId", view.id());
    out.put("studentId", view.studentId());
    out.put("submissionNumber", view.submissionNumber());
    out.put("originalFilename", view.originalFilename());
    out.put("fileSize", view.fileSize());
    out.put("status", view.status().name());
    out.put("statusLabel", statusLabel(view));
    out.put("uploadReserved", view.uploadReserved());
    out.put("problemCount", view.problemCount());
    out.put("byScope", view.byScope());
    out.put("errorMessage", view.errorMessage());
    out.put("createdAt", view.createdAt());
    out.put("startedAt", view.startedAt());
    out.put("finishedAt", view.finishedAt());

    Map<String, Object> files = new LinkedHashMap<>();
    files.put("original", fileAvailability(view, "original"));
    files.put("marked", fileAvailability(view, "marked"));
    files.put("report", fileAvailability(view, "report"));
    out.put("files", files);
    return out;
  }

  private Map<String, Object> getSubmissionDownloadUrl(CurrentUser current, JsonNode args) {
    long submissionId = requiredId(args, "submissionId", prompts.validation().invalidSubmissionId());
    String kind = requiredString(args, "kind");
    if (!"original".equals(kind) && !"marked".equals(kind) && !"report".equals(kind)) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
          "INVALID_FILE_KIND", prompts.validation().invalidKind());
    }

    SubmissionView detail = submissions.detail(current, submissionId);
    String unavailableReason = unavailableReason(detail, kind);
    if (unavailableReason != null) {
      throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,
          "FILE_NOT_AVAILABLE", unavailableReason);
    }

    SubmissionService.DownloadTicket ticket = submissions.prepareMcpDownloadUrl(current, submissionId, kind);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("submissionId", detail.id());
    out.put("kind", kind);
    out.put("downloadUrl", ticket.url());
    out.put("recommendedFilename", ticket.filename());
    out.put("expiresAt", ticket.expiresAt());
    out.put("downloadHint", prompts.downloadNextStep(ticket.url(), ticket.filename()));
    return out;
  }

  private Map<String, Object> toSubmissionPage(PageResponse<SubmissionView> result) {
    List<Map<String, Object>> items = new ArrayList<>(result.items().size());
    for (SubmissionView view : result.items()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("submissionId", view.id());
      item.put("submissionNumber", view.submissionNumber());
      item.put("originalFilename", view.originalFilename());
      item.put("fileSize", view.fileSize());
      item.put("status", view.status().name());
      item.put("statusLabel", statusLabel(view));
      item.put("uploadReserved", view.uploadReserved());
      item.put("problemCount", view.problemCount());
      item.put("createdAt", view.createdAt());
      item.put("finishedAt", view.finishedAt());
      items.add(item);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("items", items);
    out.put("total", result.total());
    out.put("page", result.page());
    out.put("size", result.size());
    return out;
  }

  private Map<String, Object> fileAvailability(SubmissionView view, String kind) {
    String reason = unavailableReason(view, kind);
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("downloadable", reason == null);
    entry.put("reasonIfUnavailable", reason);
    return entry;
  }

  private String unavailableReason(SubmissionView view, String kind) {
    var reasons = prompts.downloadUnavailable();
    if (view.uploadReserved()) {
      return reasons.uploadReserved();
    }
    if (view.status() == SubmissionStatus.FAILED) {
      return reasons.failed();
    }
    return switch (kind) {
      case "original" -> view.canDownloadOriginal() ? null : reasons.failed();
      case "marked" -> view.canDownloadMarked() ? null : reasons.markedNotReady();
      case "report" -> {
        if (view.status() != SubmissionStatus.SUCCESS) {
          yield reasons.reportNotReady();
        }
        yield view.canDownloadReport() ? null : reasons.reportNotAvailable();
      }
      default -> null;
    };
  }

  private String statusLabel(SubmissionView view) {
    var labels = prompts.statusLabels();
    if (view.uploadReserved()) {
      return labels.uploadReserved();
    }
    return switch (view.status()) {
      case PENDING -> labels.pending();
      case PROCESSING -> labels.processing();
      case SUCCESS -> labels.success();
      case FAILED -> labels.failed();
    };
  }

  private String mapDomainErrorMessage(String toolName, ApiException error) {
    var err = prompts.errors();
    return switch (error.code()) {
      case "COLLEGE_UNASSIGNED" -> err.collegeUnassigned();
      case "USERNAME_EXISTS" -> err.studentUsernameExists();
      case "UPLOAD_NOT_FOUND" -> err.uploadNotFound();
      case "UPLOAD_EXPIRED" -> err.uploadExpired();
      case "UPLOAD_SIZE_MISMATCH" -> err.uploadSizeMismatch();
      case "UPLOAD_TYPE_MISMATCH" -> err.uploadTypeMismatch();
      case "FORBIDDEN" -> "list_student_submissions".equals(toolName)
          ? err.studentNotOwned()
          : err.submissionForbidden();
      case "SUBMISSION_NOT_FOUND" -> err.submissionForbidden();
      default -> error.getMessage();
    };
  }

  private CallResult okResult(Object payload) {
    try {
      String pretty = json.writerWithDefaultPrettyPrinter().writeValueAsString(payload);
      return CallResult.ok(pretty, payload);
    } catch (JsonProcessingException impossible) {
      throw new IllegalStateException("Failed to serialize MCP tool result", impossible);
    }
  }

  private CallResult errorResult(String code, String message) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", Map.of("code", code, "message", message));
    try {
      String text = json.writerWithDefaultPrettyPrinter().writeValueAsString(body);
      return CallResult.error(text, body);
    } catch (JsonProcessingException impossible) {
      return CallResult.error(message, body);
    }
  }

  private Map<String, Object> toolDescriptor(String name, Map<String, Object> inputSchema) {
    McpPrompts.ToolPrompt prompt = prompts.tool(name);
    Map<String, Object> descriptor = new LinkedHashMap<>();
    descriptor.put("name", name);
    descriptor.put("title", prompt.title());
    descriptor.put("description", prompt.description());
    descriptor.put("inputSchema", inputSchema);
    return descriptor;
  }

  private Map<String, Object> schemaCreateThesisUpload() {
    McpPrompts.ToolPrompt prompt = prompts.tool("create_thesis_upload");
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("filename", prop("string", prompt.param("filename")));
    Map<String, Object> fileSize = prop("integer", prompt.param("fileSize"));
    fileSize.put("minimum", 1);
    fileSize.put("maximum", SubmissionService.MAX_BYTES);
    props.put("fileSize", fileSize);
    return objectSchema(props, List.of("filename", "fileSize"));
  }

  private Map<String, Object> schemaCompleteThesisUpload() {
    McpPrompts.ToolPrompt prompt = prompts.tool("complete_thesis_upload");
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("submissionId", prop("string", prompt.param("submissionId")));
    return objectSchema(props, List.of("submissionId"));
  }

  private Map<String, Object> schemaListMySubmissions() {
    McpPrompts.ToolPrompt prompt = prompts.tool("list_my_submissions");
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("page", pageProp(prompt.param("page")));
    props.put("size", sizeProp(prompt.param("size")));
    return objectSchema(props, List.of());
  }

  private Map<String, Object> schemaListGuidedStudents() {
    McpPrompts.ToolPrompt prompt = prompts.tool("list_guided_students");
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("query", prop("string", prompt.param("query")));
    props.put("page", pageProp(prompt.param("page")));
    props.put("size", sizeProp(prompt.param("size")));
    return objectSchema(props, List.of());
  }

  private Map<String, Object> schemaListStudentSubmissions() {
    McpPrompts.ToolPrompt prompt = prompts.tool("list_student_submissions");
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("studentId", prop("string", prompt.param("studentId")));
    props.put("page", pageProp(prompt.param("page")));
    props.put("size", sizeProp(prompt.param("size")));
    return objectSchema(props, List.of("studentId"));
  }

  private Map<String, Object> schemaNoArgs() {
    return objectSchema(Map.of(), List.of());
  }

  private Map<String, Object> schemaCreateGuidedStudent() {
    McpPrompts.ToolPrompt prompt = prompts.tool("create_guided_student");
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("username", prop("string", prompt.param("username")));
    props.put("name", prop("string", prompt.param("name")));
    Map<String, Object> grade = prop("integer", prompt.param("grade"));
    grade.put("minimum", 2000);
    grade.put("maximum", 2100);
    props.put("grade", grade);
    props.put("major", prop("string", prompt.param("major")));
    return objectSchema(props, List.of("username", "name", "grade"));
  }

  private Map<String, Object> schemaSubmissionIdOnly(String toolName) {
    McpPrompts.ToolPrompt prompt = prompts.tool(toolName);
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("submissionId", prop("string", prompt.param("submissionId")));
    return objectSchema(props, List.of("submissionId"));
  }

  private Map<String, Object> schemaDownloadUrl() {
    McpPrompts.ToolPrompt prompt = prompts.tool("get_submission_download_url");
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("submissionId", prop("string", prompt.param("submissionId")));
    Map<String, Object> kind = prop("string", prompt.param("kind"));
    kind.put("enum", List.of("original", "marked", "report"));
    props.put("kind", kind);
    return objectSchema(props, List.of("submissionId", "kind"));
  }

  private static Map<String, Object> pageProp(String description) {
    Map<String, Object> map = prop("integer", description);
    map.put("minimum", 1);
    map.put("default", 1);
    return map;
  }

  private static Map<String, Object> sizeProp(String description) {
    Map<String, Object> map = prop("integer", description);
    map.put("minimum", 1);
    map.put("maximum", 100);
    map.put("default", 20);
    return map;
  }

  private static Map<String, Object> prop(String type, String description) {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("type", type);
    map.put("description", description);
    return map;
  }

  private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    schema.put("properties", properties);
    schema.put("required", required);
    schema.put("additionalProperties", false);
    return schema;
  }

  private String requiredString(JsonNode args, String field) {
    JsonNode node = args.get(field);
    if (node == null || !node.isTextual() || node.asText().isBlank()) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
          "INVALID_ARGUMENT", prompts.validation().missingArg(field));
    }
    return node.asText().trim();
  }

  private String optionalString(JsonNode args, String field, String fallback) {
    JsonNode node = args.get(field);
    if (node == null || node.isNull()) return fallback;
    if (!node.isTextual()) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
          "INVALID_ARGUMENT", prompts.validation().argMustBeString(field));
    }
    return node.asText();
  }

  private int optionalInt(JsonNode args, String field, int fallback) {
    JsonNode node = args.get(field);
    if (node == null || node.isNull()) return fallback;
    if (!node.isIntegralNumber()) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
          "INVALID_ARGUMENT", prompts.validation().argMustBeInteger(field));
    }
    return node.asInt();
  }

  private static int requiredInt(JsonNode args, String field, String message) {
    JsonNode node = args.get(field);
    if (node == null || node.isNull()) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message);
    }
    if (node.isIntegralNumber()) {
      return node.asInt();
    }
    if (node.isTextual() && node.asText().trim().matches("-?[0-9]+")) {
      try {
        return Integer.parseInt(node.asText().trim());
      } catch (NumberFormatException ignored) {
        // fall through
      }
    }
    throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message);
  }

  private static long requiredIntegralLong(JsonNode args, String field, String message) {
    JsonNode node = args.get(field);
    if (node == null || node.isNull() || !node.isIntegralNumber()) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message);
    }
    return node.asLong();
  }

  private static long requiredId(JsonNode args, String field, String message) {
    JsonNode node = args.get(field);
    if (node == null || node.isNull()) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message);
    }
    long value;
    if (node.isIntegralNumber()) {
      value = node.asLong();
    } else if (node.isTextual() && node.asText().trim().matches("[1-9][0-9]*")) {
      try {
        value = Long.parseLong(node.asText().trim());
      } catch (NumberFormatException ignored) {
        throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message);
      }
    } else {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message);
    }
    if (value <= 0) {
      throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message);
    }
    return value;
  }
}
