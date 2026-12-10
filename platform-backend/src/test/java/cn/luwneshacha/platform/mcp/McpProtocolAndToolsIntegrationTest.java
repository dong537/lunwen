package cn.luwneshacha.platform.mcp;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.luwneshacha.platform.account.*;
import cn.luwneshacha.platform.auth.PasswordHasher;
import cn.luwneshacha.platform.storage.ObjectPresigner;
import cn.luwneshacha.platform.storage.ObjectStorage;
import cn.luwneshacha.platform.submission.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest(
    classes = McpProtocolAndToolsIntegrationTest.TestApplication.class,
    properties = {
        "platform.bootstrap.enabled=false",
        "spring.jackson.deserialization.fail-on-unknown-properties=true"
    })
@AutoConfigureMockMvc
class McpProtocolAndToolsIntegrationTest {
  private static final String COLLEGE = College.INFORMATION_ENGINEERING.name();
  private static final String OTHER_COLLEGE = College.PETROLEUM_ENGINEERING.name();

  @Container
  static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
    properties.add("spring.datasource.username", DATABASE::getUsername);
    properties.add("spring.datasource.password", DATABASE::getPassword);
  }

  static final class MemoryStorage implements ObjectStorage {
    final Map<String, StoredBlob> objects = new ConcurrentHashMap<>();

    record StoredBlob(byte[] bytes, String contentType) {}

    @Override
    public void put(String key, InputStream content, long size, String contentType) throws IOException {
      objects.put(key, new StoredBlob(content.readAllBytes(), contentType));
    }

    @Override
    public Optional<StoredMetadata> head(String key) {
      StoredBlob blob = objects.get(key);
      return blob == null ? Optional.empty() : Optional.of(new StoredMetadata(blob.bytes().length, blob.contentType(), "etag"));
    }

    @Override
    public StoredObject get(String key) throws IOException {
      StoredBlob blob = objects.get(key);
      if (blob == null) throw new IOException("Missing " + key);
      return new StoredObject(new ByteArrayInputStream(blob.bytes()), blob.bytes().length);
    }

    @Override
    public void deletePrefix(String prefix) {
      objects.keySet().removeIf(k -> k.startsWith(prefix));
    }
  }

  static final class StubPresigner implements ObjectPresigner {
    @Override
    public UploadTicket uploadUrl(String key, long size, String contentType, Instant expiresAt) {
      try {
        URL url = URI.create("https://cos.example.test/" + key + "?size=" + size).toURL();
        return new UploadTicket(url, expiresAt);
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }

    @Override
    public DownloadTicket downloadUrl(String key, String filename, Instant expiresAt) {
      try {
        URL url = URI.create("https://cos.example.test/" + key + "?dl=1").toURL();
        return new DownloadTicket(url, filename, expiresAt);
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @ComponentScan(
      basePackages = {
          "cn.luwneshacha.platform.account",
          "cn.luwneshacha.platform.auth",
          "cn.luwneshacha.platform.common",
          "cn.luwneshacha.platform.mcp"
      },
      excludeFilters = @ComponentScan.Filter(
          type = FilterType.ANNOTATION,
          classes = {SpringBootConfiguration.class, TestConfiguration.class}))
  @EntityScan({
      "cn.luwneshacha.platform.account",
      "cn.luwneshacha.platform.submission",
      "cn.luwneshacha.platform.handbook",
      "cn.luwneshacha.platform.mcp"
  })
  @EnableJpaRepositories({
      "cn.luwneshacha.platform.account",
      "cn.luwneshacha.platform.submission",
      "cn.luwneshacha.platform.handbook",
      "cn.luwneshacha.platform.mcp"
  })
  static class TestApplication {
    @Bean MemoryStorage memoryStorage() { return new MemoryStorage(); }
    @Bean StubPresigner stubPresigner() { return new StubPresigner(); }

    @Bean
    SubmissionService submissionService(
        SubmissionRepository submissions,
        UserRepository users,
        MemoryStorage storage,
        PlatformTransactionManager transactions,
        StubPresigner presigner) {
      // Deliberately set PROXY mode to prove MCP pre-signed flows are decoupled from browser TRANSFER_MODE.
      return new SubmissionService(
          submissions,
          users,
          storage,
          transactions,
          presigner,
          new TransferProperties(TransferProperties.Mode.PROXY, 600));
    }
  }

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired UserRepository users;
  @Autowired MajorCatalogRepository majors;
  @Autowired SubmissionRepository submissions;
  @Autowired McpApiKeyRepository mcpKeys;
  @Autowired MemoryStorage storage;
  @Autowired PasswordHasher passwords;
  @Autowired JdbcTemplate jdbc;

  User schoolAdmin;
  User collegeAdmin;
  User teacher;
  User otherTeacher;
  User unassignedTeacher;
  User studentA;
  User studentB;
  User studentOfCollegeAdmin;

  String studentKey;
  String studentBKey;
  String teacherKey;
  String collegeAdminKey;
  String unassignedTeacherKey;

  @BeforeEach
  void seed() {
    mcpKeys.deleteAll();
    submissions.deleteAll();
    users.findAll().stream().filter(u -> u.getRole() == Role.STUDENT).forEach(users::delete);
    users.deleteAll();
    majors.deleteAll();
    storage.objects.clear();

    majors.save(new MajorCatalog(COLLEGE, "计算机科学与技术"));
    MajorCatalog disabledMajor = new MajorCatalog(COLLEGE, "已停用专业");
    disabledMajor.setActive(false);
    majors.save(disabledMajor);
    majors.save(new MajorCatalog(OTHER_COLLEGE, "石油工程"));

    String hash = passwords.encode("Password1");
    schoolAdmin = users.save(new User("admin_school", hash, Role.ADMIN, "校管", null, null, null, false));
    collegeAdmin = users.save(new User("admin_college", hash, Role.ADMIN, "院管导师", null, null, COLLEGE, false));
    teacher = users.save(new User("teacher_a", hash, Role.TEACHER, "张老师", null, null, COLLEGE, false));
    otherTeacher = users.save(new User("teacher_b", hash, Role.TEACHER, "李老师", null, null, COLLEGE, false));
    unassignedTeacher = users.save(new User("teacher_unassigned", hash, Role.TEACHER, "无学院老师", null, null, null, false));

    studentA = users.save(new User("20230001", hash, Role.STUDENT, "王同学", "计算机科学与技术", teacher.getId(), COLLEGE, false, 2023));
    studentB = users.save(new User("20230002", hash, Role.STUDENT, "赵同学", "计算机科学与技术", otherTeacher.getId(), COLLEGE, false, 2023));
    studentOfCollegeAdmin = users.save(new User("20230003", hash, Role.STUDENT, "钱同学", "计算机科学与技术", collegeAdmin.getId(), COLLEGE, false, 2023));

    studentKey = saveKey(studentA, "stu-key");
    studentBKey = saveKey(studentB, "stub-key");
    teacherKey = saveKey(teacher, "teacher-key");
    collegeAdminKey = saveKey(collegeAdmin, "college-key");
    unassignedTeacherKey = saveKey(unassignedTeacher, "unassigned-key");
  }

  @Test
  void protocolAuthIsolationNegotiationAndToolListing() throws Exception {
    // Missing or invalid key -> 401
    mvc.perform(post("/api/mcp").contentType("application/json").content("{}"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("WWW-Authenticate", "Bearer realm=\"mcp\""));
    mvc.perform(post("/api/mcp").header("Authorization", "Bearer tpk_invalid").content("{}"))
        .andExpect(status().isUnauthorized());

    // Browser session cookie without Bearer key MUST NOT authenticate /api/mcp
    MockHttpSession session = loginSession(studentA.getUsername(), COLLEGE);
    mvc.perform(post("/api/mcp").session(session).contentType("application/json")
            .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
        .andExpect(status().isUnauthorized());

    // School admin key (even if inserted manually) -> 403
    String forbiddenKey = saveKey(schoolAdmin, "school-forbidden");
    mvc.perform(post("/api/mcp").header("Authorization", "Bearer " + forbiddenKey).content("{}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error.code").value("MCP_ROLE_FORBIDDEN"));

    // GET /api/mcp -> 405, DELETE /api/mcp -> 204
    mvc.perform(get("/api/mcp").header("Authorization", "Bearer " + studentKey))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(header().string("Allow", "POST"));
    mvc.perform(delete("/api/mcp").header("Authorization", "Bearer " + studentKey))
        .andExpect(status().isNoContent());

    // Initialize tolerates extra client fields despite spring.jackson.deserialization.fail-on-unknown-properties=true
    String initPayload = """
        {
          "jsonrpc": "2.0",
          "id": 1,
          "method": "initialize",
          "params": {
            "protocolVersion": "2025-06-18",
            "capabilities": { "roots": { "listChanged": true }, "experimentalFeature": {} },
            "clientInfo": { "name": "e2e-agent", "version": "1.0", "extraMeta": "ignored" },
            "_meta": { "trace": "ok" }
          }
        }
        """;
    mvc.perform(post("/api/mcp").header("Authorization", "Bearer " + studentKey)
            .header("Accept", "application/json, text/event-stream")
            .contentType("application/json").content(initPayload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result.protocolVersion").value("2025-06-18"))
        .andExpect(jsonPath("$.result.capabilities.tools.listChanged").value(false))
        .andExpect(jsonPath("$.result.instructions").value(org.hamcrest.Matchers.containsString("学生端")));

    // last_used_at should have been updated
    assertNotNull(mcpKeys.findByApiKey(studentKey).orElseThrow().getLastUsedAt());

    // Notification -> 202 Accepted
    mvc.perform(post("/api/mcp").header("Authorization", "Bearer " + studentKey)
            .contentType("application/json")
            .content("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"))
        .andExpect(status().isAccepted())
        .andExpect(content().string(""));

    // Parse error -> -32700; Unknown method -> -32601
    mvc.perform(post("/api/mcp").header("Authorization", "Bearer " + studentKey)
            .contentType("application/json").content("{bad json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.error.code").value(-32700));
    mvc.perform(post("/api/mcp").header("Authorization", "Bearer " + studentKey)
            .contentType("application/json").content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"unknown/op\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.error.code").value(-32601));

    // Student tools/list has exact 5 tools
    JsonNode studentTools = rpc(studentKey, "tools/list", Map.of()).get("result").get("tools");
    assertEquals(5, studentTools.size());
    Set<String> stuNames = new HashSet<>();
    studentTools.forEach(t -> stuNames.add(t.get("name").asText()));
    assertEquals(Set.of("create_thesis_upload", "complete_thesis_upload", "list_my_submissions",
        "get_submission_detail", "get_submission_download_url"), stuNames);

    // Teacher & college admin tools/list have exact 6 supervisor tools
    JsonNode teacherTools = rpc(teacherKey, "tools/list", Map.of()).get("result").get("tools");
    assertEquals(6, teacherTools.size());
    Set<String> supNames = new HashSet<>();
    teacherTools.forEach(t -> supNames.add(t.get("name").asText()));
    assertEquals(Set.of("list_guided_students", "list_student_submissions", "list_college_majors",
        "create_guided_student", "get_submission_detail", "get_submission_download_url"), supNames);

    JsonNode collegeTools = rpc(collegeAdminKey, "tools/list", Map.of()).get("result").get("tools");
    assertEquals(6, collegeTools.size());

    // Cross-role tool invocation rejected cleanly with isError=true
    JsonNode crossRole = callTool(studentKey, "list_guided_students", Map.of());
    assertTrue(crossRole.get("isError").asBoolean());
    assertTrue(crossRole.get("content").get(0).get("text").asText().contains("无权执行该操作"));

    JsonNode teacherCreateUpload = callTool(teacherKey, "create_thesis_upload",
        Map.of("filename", "test.docx", "fileSize", 1024));
    assertTrue(teacherCreateUpload.get("isError").asBoolean());
  }

  @Test
  void studentUploadFlowDownloadReasonsAndCrossStudentIsolation() throws Exception {
    // Empty list initially
    JsonNode emptyList = callTool(studentKey, "list_my_submissions", Map.of());
    assertFalse(emptyList.get("isError").asBoolean());
    assertEquals(0, emptyList.get("structuredContent").get("total").asInt());

    // Invalid file type rejected
    JsonNode pdfAttempt = callTool(studentKey, "create_thesis_upload",
        Map.of("filename", "paper.pdf", "fileSize", 100));
    assertTrue(pdfAttempt.get("isError").asBoolean());

    // Request upload ticket
    byte[] docxBytes = new byte[] {0x50, 0x4b, 0x03, 0x04, 1, 2, 3, 4};
    JsonNode ticket = callTool(studentKey, "create_thesis_upload",
        Map.of("filename", "毕业论文_终稿.docx", "fileSize", docxBytes.length));
    assertFalse(ticket.get("isError").asBoolean());
    JsonNode ticketData = ticket.get("structuredContent");
    String submissionId = ticketData.get("submissionId").asText();
    String uploadUrl = ticketData.get("uploadUrl").asText();
    assertEquals("PUT", ticketData.get("method").asText());
    assertTrue(ticketData.get("nextStepHint").asText().contains(uploadUrl));

    // Completing before actual upload -> clear Chinese error
    JsonNode missingUpload = callTool(studentKey, "complete_thesis_upload", Map.of("submissionId", submissionId));
    assertTrue(missingUpload.get("isError").asBoolean());
    assertTrue(missingUpload.get("content").get(0).get("text").asText().contains("尚未收到上传的论文文件"));

    // Wrong file size -> error & failure cleanup
    Submission reserved = submissions.findById(Long.parseLong(submissionId)).orElseThrow();
    storage.put(reserved.getStorageDir() + "/original.docx", new ByteArrayInputStream(new byte[] {1, 2}), 2, SubmissionService.DOCX);
    JsonNode mismatch = callTool(studentKey, "complete_thesis_upload", Map.of("submissionId", submissionId));
    assertTrue(mismatch.get("isError").asBoolean());
    assertTrue(mismatch.get("content").get(0).get("text").asText().contains("不一致"));

    // Fresh upload with exact bytes and DOCX Content-Type
    JsonNode ticket2 = callTool(studentKey, "create_thesis_upload",
        Map.of("filename", "毕业论文_终稿.docx", "fileSize", docxBytes.length));
    String sub2Id = ticket2.get("structuredContent").get("submissionId").asText();
    Submission sub2 = submissions.findById(Long.parseLong(sub2Id)).orElseThrow();

    // Before completing upload, detail shows uploadReserved=true and files unavailable
    JsonNode reservedDetail = callTool(studentKey, "get_submission_detail", Map.of("submissionId", sub2Id));
    assertTrue(reservedDetail.get("structuredContent").get("uploadReserved").asBoolean());
    assertFalse(reservedDetail.get("structuredContent").get("files").get("original").get("downloadable").asBoolean());
    JsonNode downloadWhileReserved = callTool(studentKey, "get_submission_download_url",
        Map.of("submissionId", sub2Id, "kind", "original"));
    assertTrue(downloadWhileReserved.get("isError").asBoolean());
    assertTrue(downloadWhileReserved.get("content").get(0).get("text").asText().contains("尚未完成上传"));

    // Upload matching object to storage and complete
    storage.put(sub2.getStorageDir() + "/original.docx", new ByteArrayInputStream(docxBytes), docxBytes.length, SubmissionService.DOCX);
    JsonNode completed = callTool(studentKey, "complete_thesis_upload", Map.of("submissionId", sub2Id));
    assertFalse(completed.get("isError").asBoolean());
    assertEquals("PENDING", completed.get("structuredContent").get("status").asText());
    assertEquals("排队检查中", completed.get("structuredContent").get("statusLabel").asText());
    assertTrue(completed.get("structuredContent").get("nextStepHint").asText().contains(sub2Id));

    // While PENDING, original is downloadable while marked/report return specific Chinese reasons
    JsonNode origDl = callTool(studentKey, "get_submission_download_url",
        Map.of("submissionId", sub2Id, "kind", "original"));
    assertFalse(origDl.get("isError").asBoolean());
    assertTrue(origDl.get("structuredContent").get("downloadUrl").asText().contains("original.docx"));

    JsonNode markedPending = callTool(studentKey, "get_submission_download_url",
        Map.of("submissionId", sub2Id, "kind", "marked"));
    assertTrue(markedPending.get("isError").asBoolean());
    assertTrue(markedPending.get("content").get(0).get("text").asText().contains("带批注的论文"));

    // Cross-student B cannot inspect or download studentA's submission
    assertTrue(callTool(studentBKey, "get_submission_detail", Map.of("submissionId", sub2Id)).get("isError").asBoolean());
    assertTrue(callTool(studentBKey, "get_submission_download_url", Map.of("submissionId", sub2Id, "kind", "original"))
        .get("isError").asBoolean());

    // Simulate worker completion with problemCount, byScope, and reportAvailable=true
    jdbc.update("""
        UPDATE submission
        SET status = 'SUCCESS', attempts = 1, problem_count = 3, report_available = true,
            by_scope = '{"封面":1,"正文":2}'::jsonb,
            started_at = NOW(), finished_at = NOW(), updated_at = NOW()
        WHERE id = ?
        """, Long.parseLong(sub2Id));

    JsonNode detail = callTool(studentKey, "get_submission_detail", Map.of("submissionId", sub2Id)).get("structuredContent");
    assertEquals("SUCCESS", detail.get("status").asText());
    assertEquals(3, detail.get("problemCount").asInt());
    assertEquals(1, detail.get("byScope").get("封面").asInt());
    assertTrue(detail.get("files").get("marked").get("downloadable").asBoolean());
    assertTrue(detail.get("files").get("report").get("downloadable").asBoolean());

    JsonNode markedDl = callTool(studentKey, "get_submission_download_url",
        Map.of("submissionId", sub2Id, "kind", "marked")).get("structuredContent");
    assertEquals("毕业论文_终稿.marked.docx", markedDl.get("recommendedFilename").asText());

    JsonNode reportDl = callTool(studentKey, "get_submission_download_url",
        Map.of("submissionId", sub2Id, "kind", "report")).get("structuredContent");
    assertEquals("毕业论文_终稿.report.docx", reportDl.get("recommendedFilename").asText());
  }

  @Test
  void supervisorScopingMajorsStudentCreationAndTransferRevocation() throws Exception {
    // 1. Seed a successful submission for studentA and no submission for studentOfCollegeAdmin
    Submission subA = submissions.save(new Submission(studentA.getId(), "paperA.docx", 2048L, "submissions/a1", Instant.now()));
    jdbc.update("""
        UPDATE submission
        SET status = 'SUCCESS', attempts = 1, problem_count = 4, report_available = true,
            by_scope = '{"参考文献":4}'::jsonb, started_at = NOW(), finished_at = NOW(), updated_at = NOW()
        WHERE id = ?
        """, subA.getId());

    // Teacher sees studentA with stats
    JsonNode teacherStudents = callTool(teacherKey, "list_guided_students", Map.of("query", "20230001"))
        .get("structuredContent");
    assertEquals(1, teacherStudents.get("total").asInt());
    JsonNode rowA = teacherStudents.get("items").get(0);
    assertEquals("20230001", rowA.get("username").asText());
    assertEquals(1, rowA.get("successSubmissionCount").asInt());
    assertEquals(4, rowA.get("latestProblemCount").asInt());
    assertFalse(rowA.get("lastSuccessSubmittedAt").isNull());

    // College admin ONLY sees studentOfCollegeAdmin (not teacher's studentA or otherTeacher's studentB),
    // and student with no successful submissions returns count=0, time=null, problemCount=null
    JsonNode collegeStudents = callTool(collegeAdminKey, "list_guided_students", Map.of()).get("structuredContent");
    assertEquals(1, collegeStudents.get("total").asInt());
    JsonNode rowC = collegeStudents.get("items").get(0);
    assertEquals("20230003", rowC.get("username").asText());
    assertEquals(0, rowC.get("successSubmissionCount").asInt());
    assertTrue(rowC.get("lastSuccessSubmittedAt").isNull());
    assertTrue(rowC.get("latestProblemCount").isNull());

    // College admin cannot inspect teacher's studentA submissions or detail
    JsonNode forbiddenHistory = callTool(collegeAdminKey, "list_student_submissions",
        Map.of("studentId", studentA.getId().toString()));
    assertTrue(forbiddenHistory.get("isError").asBoolean());
    assertTrue(callTool(collegeAdminKey, "get_submission_detail", Map.of("submissionId", subA.getId().toString()))
        .get("isError").asBoolean());

    // Teacher lists studentA submissions and downloads marked file
    JsonNode history = callTool(teacherKey, "list_student_submissions",
        Map.of("studentId", studentA.getId().toString())).get("structuredContent");
    assertEquals("王同学", history.get("student").get("name").asText());
    assertEquals(1, history.get("submissions").get("total").asInt());
    assertFalse(callTool(teacherKey, "get_submission_download_url",
        Map.of("submissionId", subA.getId().toString(), "kind", "marked")).get("isError").asBoolean());

    // Teacher queries enabled majors (disabled major excluded)
    JsonNode majorsRes = callTool(teacherKey, "list_college_majors", Map.of()).get("structuredContent");
    assertEquals(1, majorsRes.get("majors").size());
    assertEquals("计算机科学与技术", majorsRes.get("majors").get(0).get("name").asText());

    // Teacher creates new student -> inherits college, teacher, password 123456, mustChangePassword=false
    JsonNode created = callTool(teacherKey, "create_guided_student", Map.of(
        "username", "20230099",
        "name", "孙新同学",
        "grade", 2023,
        "major", "计算机科学与技术"));
    assertFalse(created.get("isError").asBoolean());
    JsonNode createdStu = created.get("structuredContent").get("student");
    assertEquals(COLLEGE, createdStu.get("collegeCode").asText());
    assertEquals(teacher.getId().toString(), createdStu.get("teacherId").asText());
    assertFalse(createdStu.get("mustChangePassword").asBoolean());
    User savedNew = users.findByUsername("20230099").orElseThrow();
    assertTrue(passwords.matches("123456", savedNew.getPasswordHash()));

    // Duplicate username rejected without modifying existing studentB or transferring teacher
    JsonNode dup = callTool(teacherKey, "create_guided_student", Map.of(
        "username", "20230002",
        "name", "恶意覆盖",
        "grade", 2024));
    assertTrue(dup.get("isError").asBoolean());
    assertTrue(dup.get("content").get(0).get("text").asText().contains("已存在"));
    User untouchedB = users.findById(studentB.getId()).orElseThrow();
    assertEquals(otherTeacher.getId(), untouchedB.getTeacherId());
    assertEquals("赵同学", untouchedB.getName());

    // Unassigned teacher rejected on both majors and create_guided_student
    JsonNode unassignedMajors = callTool(unassignedTeacherKey, "list_college_majors", Map.of());
    assertTrue(unassignedMajors.get("isError").asBoolean());
    assertTrue(unassignedMajors.get("content").get(0).get("text").asText().contains("尚未分配所属学院"));
    JsonNode unassignedCreate = callTool(unassignedTeacherKey, "create_guided_student",
        Map.of("username", "20230100", "name", "测试", "grade", 2023));
    assertTrue(unassignedCreate.get("isError").asBoolean());
    assertTrue(unassignedCreate.get("content").get(0).get("text").asText().contains("尚未分配所属学院"));

    // Reassign studentA to otherTeacher -> original teacher immediately loses access
    studentA.updateProfile(studentA.getName(), studentA.getMajor(), otherTeacher.getId(), COLLEGE, 2023);
    users.saveAndFlush(studentA);
    assertTrue(callTool(teacherKey, "list_student_submissions",
        Map.of("studentId", studentA.getId().toString())).get("isError").asBoolean());
    assertTrue(callTool(teacherKey, "get_submission_detail",
        Map.of("submissionId", subA.getId().toString())).get("isError").asBoolean());
    assertTrue(callTool(teacherKey, "get_submission_download_url",
        Map.of("submissionId", subA.getId().toString(), "kind", "marked")).get("isError").asBoolean());
  }

  private JsonNode callTool(String apiKey, String name, Map<String, Object> arguments) throws Exception {
    return rpc(apiKey, "tools/call", Map.of("name", name, "arguments", arguments)).get("result");
  }

  private JsonNode rpc(String apiKey, String method, Map<String, Object> params) throws Exception {
    String body = mvc.perform(post("/api/mcp")
            .header("Authorization", "Bearer " + apiKey)
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of(
                "jsonrpc", "2.0",
                "id", UUID.randomUUID().toString(),
                "method", method,
                "params", params))))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    return json.readTree(body);
  }

  private String saveKey(User user, String name) {
    String raw = "tpk_" + UUID.randomUUID().toString().replace("-", "");
    mcpKeys.saveAndFlush(new McpApiKey(user.getId(), name, raw, Instant.now()));
    return raw;
  }

  private MockHttpSession loginSession(String username, String collegeCode) throws Exception {
    MockHttpSession session = new MockHttpSession();
    String csrfRaw = mvc.perform(get("/api/auth/csrf").session(session))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    JsonNode csrf = json.readTree(csrfRaw).get("data");
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("username", username);
    body.put("password", "Password1");
    body.put("collegeCode", collegeCode);
    mvc.perform(post("/api/auth/login")
            .session(session)
            .header(csrf.get("headerName").asText(), csrf.get("token").asText())
            .contentType("application/json")
            .content(json.writeValueAsBytes(body)))
        .andExpect(status().isOk());
    return session;
  }
}
