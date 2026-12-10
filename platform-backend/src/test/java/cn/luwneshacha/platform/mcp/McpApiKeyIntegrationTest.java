package cn.luwneshacha.platform.mcp;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.luwneshacha.platform.account.*;
import cn.luwneshacha.platform.auth.PasswordHasher;
import cn.luwneshacha.platform.handbook.HandbookInspectionRepository;
import cn.luwneshacha.platform.storage.ObjectPresigner;
import cn.luwneshacha.platform.storage.ObjectStorage;
import cn.luwneshacha.platform.submission.Submission;
import cn.luwneshacha.platform.submission.SubmissionRepository;
import cn.luwneshacha.platform.submission.SubmissionService;
import cn.luwneshacha.platform.submission.TransferProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest(
    classes = McpApiKeyIntegrationTest.TestApplication.class,
    properties = {"platform.bootstrap.enabled=false"})
@AutoConfigureMockMvc
class McpApiKeyIntegrationTest {
  private static final String COLLEGE = College.INFORMATION_ENGINEERING.name();

  @Container
  static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
    properties.add("spring.datasource.username", DATABASE::getUsername);
    properties.add("spring.datasource.password", DATABASE::getPassword);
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
    @Bean
    SubmissionService submissionService(
        SubmissionRepository submissions,
        UserRepository users,
        org.springframework.transaction.PlatformTransactionManager transactions) {
      return new SubmissionService(
          submissions,
          users,
          org.mockito.Mockito.mock(ObjectStorage.class),
          transactions,
          org.mockito.Mockito.mock(ObjectPresigner.class),
          new TransferProperties(TransferProperties.Mode.DIRECT, 600));
    }
  }

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired UserRepository users;
  @Autowired McpApiKeyRepository mcpKeys;
  @Autowired SubmissionRepository submissions;
  @Autowired HandbookInspectionRepository handbooks;
  @Autowired PasswordHasher passwords;

  User schoolAdmin;
  User collegeAdmin;
  User teacher;
  User student;
  User studentWithSubmission;

  @BeforeEach
  void seed() {
    mcpKeys.deleteAll();
    handbooks.deleteAll();
    submissions.deleteAll();
    users.findAll().stream().filter(u -> u.getRole() == Role.STUDENT).forEach(users::delete);
    users.deleteAll();

    String hash = passwords.encode("Password1");
    schoolAdmin = users.save(new User("school_admin", hash, Role.ADMIN, "校级管理员", null, null, null, false));
    collegeAdmin = users.save(new User("college_admin", hash, Role.ADMIN, "院级管理员", null, null, COLLEGE, false));
    teacher = users.save(new User("teacher01", hash, Role.TEACHER, "导师甲", null, null, COLLEGE, false));
    student = users.save(new User("stu01", hash, Role.STUDENT, "学生甲", null, teacher.getId(), COLLEGE, false, 2023));
    studentWithSubmission = users.save(new User("stu02", hash, Role.STUDENT, "学生乙", null, teacher.getId(), COLLEGE, false, 2023));
    submissions.save(new Submission(studentWithSubmission.getId(), "paper.docx", 1024L, "submissions/s1", java.time.Instant.now()));
  }

  @Test
  void plaintextKeysCanBeReViewedByOwnerAndSchoolAdminIsBlocked() throws Exception {
    AuthContext stuAuth = login(student.getUsername(), COLLEGE);
    String createdBody = mvc.perform(post("/api/mcp-keys")
            .session(stuAuth.session()).header(stuAuth.header(), stuAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "本地 Claude Code"))))
        .andExpect(status().isCreated())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.data.name").value("本地 Claude Code"))
        .andReturn().getResponse().getContentAsString();
    JsonNode created = json.readTree(createdBody).get("data");
    String apiKey = created.get("apiKey").asText();
    String keyId = created.get("id").asText();
    assertTrue(apiKey.startsWith("tpk_"));

    McpApiKey persisted = mcpKeys.findById(Long.parseLong(keyId)).orElseThrow();
    assertEquals(apiKey, persisted.getApiKey());

    mvc.perform(get("/api/mcp-keys").session(stuAuth.session()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].apiKey").value(apiKey))
        .andExpect(jsonPath("$.data[0].keyPrefix").value(apiKey.substring(0, 12)));

    AuthContext teacherAuth = login(teacher.getUsername(), COLLEGE);
    mvc.perform(delete("/api/mcp-keys/" + keyId)
            .session(teacherAuth.session()).header(teacherAuth.header(), teacherAuth.token()))
        .andExpect(status().isNotFound());

    AuthContext collegeAuth = login(collegeAdmin.getUsername(), COLLEGE);
    mvc.perform(post("/api/mcp-keys")
            .session(collegeAuth.session()).header(collegeAuth.header(), collegeAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "院管密钥"))))
        .andExpect(status().isCreated());

    AuthContext schoolAuth = login(schoolAdmin.getUsername(), null);
    mvc.perform(get("/api/mcp-keys").session(schoolAuth.session()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error.code").value("MCP_ROLE_FORBIDDEN"));
    mvc.perform(post("/api/mcp-keys")
            .session(schoolAuth.session()).header(schoolAuth.header(), schoolAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "校管密钥"))))
        .andExpect(status().isForbidden());
  }

  @Test
  void enforcesTenKeyLimitAndMustChangePasswordRule() throws Exception {
    AuthContext stuAuth = login(student.getUsername(), COLLEGE);
    String lastKeyId = null;
    for (int i = 1; i <= 10; i++) {
      String body = mvc.perform(post("/api/mcp-keys")
              .session(stuAuth.session()).header(stuAuth.header(), stuAuth.token())
              .contentType("application/json")
              .content(json.writeValueAsBytes(Map.of("name", "Key-" + i))))
          .andExpect(status().isCreated())
          .andReturn().getResponse().getContentAsString();
      lastKeyId = json.readTree(body).get("data").get("id").asText();
    }

    mvc.perform(post("/api/mcp-keys")
            .session(stuAuth.session()).header(stuAuth.header(), stuAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "Key-11"))))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("API_KEY_LIMIT_EXCEEDED"));

    mvc.perform(delete("/api/mcp-keys/" + lastKeyId)
            .session(stuAuth.session()).header(stuAuth.header(), stuAuth.token()))
        .andExpect(status().isOk());

    mvc.perform(post("/api/mcp-keys")
            .session(stuAuth.session()).header(stuAuth.header(), stuAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "Key-11"))))
        .andExpect(status().isCreated());

    User pendingTeacher = users.save(new User("pending_t", passwords.encode("123456"), Role.TEACHER,
        "待改密教师", null, null, COLLEGE, true));
    AuthContext pendingAuth = loginWithPassword(pendingTeacher.getUsername(), "123456", COLLEGE);
    mvc.perform(get("/api/mcp-keys").session(pendingAuth.session()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
  }

  @Test
  void selfPasswordChangeAndCollegeAdminPromotionPreserveKeysWhileAdminActionsRevokeThem() throws Exception {
    AuthContext schoolAuth = login(schoolAdmin.getUsername(), null);

    // 1. Student self-changes password -> API key remains intact
    AuthContext stuAuth = login(student.getUsername(), COLLEGE);
    mvc.perform(post("/api/mcp-keys")
            .session(stuAuth.session()).header(stuAuth.header(), stuAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "Student-Key"))))
        .andExpect(status().isCreated());

    AuthContext stuCsrf = refreshCsrf(stuAuth.session());
    mvc.perform(post("/api/auth/password")
            .session(stuAuth.session()).header(stuCsrf.header(), stuCsrf.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of(
                "oldPassword", "Password1",
                "newPassword", "Password2",
                "confirmPassword", "Password2"))))
        .andExpect(status().isOk());
    assertEquals(1, mcpKeys.countByUserId(student.getId()));

    // 2. Teacher promoted to college admin -> API key remains intact
    AuthContext teacherAuth = login(teacher.getUsername(), COLLEGE);
    mvc.perform(post("/api/mcp-keys")
            .session(teacherAuth.session()).header(teacherAuth.header(), teacherAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "Teacher-Key"))))
        .andExpect(status().isCreated());
    mvc.perform(post("/api/admin/users/" + teacher.getId() + "/college-admin")
            .session(schoolAuth.session()).header(schoolAuth.header(), schoolAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("expectedCollegeCode", COLLEGE))))
        .andExpect(status().isOk());
    assertEquals(1, mcpKeys.countByUserId(teacher.getId()));

    // 3. Admin resets student's password -> student's API key is revoked
    mvc.perform(post("/api/admin/users/" + student.getId() + "/reset-password")
            .session(schoolAuth.session()).header(schoolAuth.header(), schoolAuth.token()))
        .andExpect(status().isOk());
    assertEquals(0, mcpKeys.countByUserId(student.getId()));

    // 4. Admin disables teacher -> teacher's API key is revoked
    mvc.perform(post("/api/admin/users/" + teacher.getId() + "/active")
            .session(schoolAuth.session()).header(schoolAuth.header(), schoolAuth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("active", false))))
        .andExpect(status().isOk());
    assertEquals(0, mcpKeys.countByUserId(teacher.getId()));

    // 5. Admin deletes studentWithSubmission (deactivated due to submission) -> key revoked
    AuthContext stu2Auth = login(studentWithSubmission.getUsername(), COLLEGE);
    mvc.perform(post("/api/mcp-keys")
            .session(stu2Auth.session()).header(stu2Auth.header(), stu2Auth.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("name", "Stu2-Key"))))
        .andExpect(status().isCreated());
    assertEquals(1, mcpKeys.countByUserId(studentWithSubmission.getId()));

    mvc.perform(delete("/api/admin/users/" + studentWithSubmission.getId())
            .session(schoolAuth.session()).header(schoolAuth.header(), schoolAuth.token()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.outcome").value("DEACTIVATED"));
    assertEquals(0, mcpKeys.countByUserId(studentWithSubmission.getId()));
  }

  private AuthContext login(String username, String collegeCode) throws Exception {
    return loginWithPassword(username, "Password1", collegeCode);
  }

  private AuthContext loginWithPassword(String username, String password, String collegeCode) throws Exception {
    MockHttpSession session = new MockHttpSession();
    AuthContext csrf = refreshCsrf(session);
    Map<String, Object> body = new java.util.LinkedHashMap<>();
    body.put("username", username);
    body.put("password", password);
    body.put("collegeCode", collegeCode);
    mvc.perform(post("/api/auth/login")
            .session(session).header(csrf.header(), csrf.token())
            .contentType("application/json")
            .content(json.writeValueAsBytes(body)))
        .andExpect(status().isOk());
    return refreshCsrf(session);
  }

  private AuthContext refreshCsrf(MockHttpSession session) throws Exception {
    String raw = mvc.perform(get("/api/auth/csrf").session(session))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    JsonNode data = json.readTree(raw).get("data");
    return new AuthContext(session, data.get("headerName").asText(), data.get("token").asText());
  }

  private record AuthContext(MockHttpSession session, String header, String token) {}
}
