package cn.luwneshacha.platform.account;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.luwneshacha.platform.auth.*;
import cn.luwneshacha.platform.common.ApiExceptionHandler;
import cn.luwneshacha.platform.common.RequestIdFilter;
import cn.luwneshacha.platform.handbook.HandbookInspectionRepository;
import cn.luwneshacha.platform.submission.SubmissionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/** Actual HTTP/security/service behavior with only persistence isolated; not a PostgreSQL test. */
@WebMvcTest(properties = "spring.jackson.deserialization.fail-on-unknown-properties=true")
@ContextConfiguration(classes = {SecurityConfig.class, SecurityResponses.class, ApiExceptionHandler.class,
    RequestIdFilter.class, UserController.class, AuthController.class, TeacherAdminConversionHttpTest.Services.class})
class TeacherAdminConversionHttpTest {
  private static final String COLLEGE = College.INFORMATION_ENGINEERING.name();
  @TestConfiguration(proxyBeanMethods = false)
  static class Services {
    @Bean AdminScope scope(UserRepository users) { return new AdminScope(users); }
    @Bean UserService accounts(UserRepository users, PasswordHasher passwords, Validator validator, AdminScope scope,
        MajorService majors, SubmissionRepository submissions, HandbookInspectionRepository handbooks,
        MajorAssignmentLock assignments) {
      return new UserService(users, passwords, validator, scope, majors, submissions, handbooks, assignments);
    }
  }
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @MockitoBean UserRepository users;
  @MockitoBean PasswordHasher passwords;
  @MockitoBean MajorService majors;
  @MockitoBean SubmissionRepository submissions;
  @MockitoBean HandbookInspectionRepository handbooks;
  @MockitoBean MajorAssignmentLock assignments;
  @MockitoBean AuthService auth;
  private final Map<Long, User> accounts = new HashMap<>();
  private User school, administrator, teacher, student;

  @BeforeEach void setup() {
    school = user(1, Role.ADMIN, null);
    administrator = user(2, Role.ADMIN, COLLEGE);
    teacher = user(3, Role.TEACHER, COLLEGE);
    student = user(4, Role.STUDENT, COLLEGE);
    teacher.updateProfile("原教师姓名", "历史专业", null);
    student.updateProfile("原学生", null, teacher.getId(), COLLEGE, 2023);
    when(users.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(accounts.get(call.getArgument(0))));
    when(users.findByIdForUpdate(anyLong())).thenAnswer(call -> Optional.ofNullable(accounts.get(call.getArgument(0))));
    when(users.findByUsername(anyString())).thenAnswer(call -> accounts.values().stream()
        .filter(value -> value.getUsername().equals(call.getArgument(0))).findFirst());
    when(users.existsByUsername(anyString())).thenAnswer(call -> accounts.values().stream()
        .anyMatch(value -> value.getUsername().equals(call.getArgument(0))));
    when(users.saveAndFlush(any())).thenAnswer(call -> {
      User value = call.getArgument(0);
      if (value.getId() == null) ReflectionTestUtils.setField(value, "id", 99L);
      accounts.put(value.getId(), value);
      return value;
    });
    when(passwords.encode("123456")).thenReturn("initial-hash");
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void schoolAdminConvertsTheSameTeacherAndPreservesCredentialsAndStudentRelationships(boolean mustChange) throws Exception {
    teacher.changePassword("original-hash", mustChange);
    Instant created = teacher.getCreatedAt();
    convert(school, teacher.getId()).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.id").value("3"))
        .andExpect(jsonPath("$.data.username").value("account3"))
        .andExpect(jsonPath("$.data.name").value("原教师姓名"))
        .andExpect(jsonPath("$.data.role").value("ADMIN"))
        .andExpect(jsonPath("$.data.collegeCode").value(COLLEGE))
        .andExpect(jsonPath("$.data.major").isEmpty())
        .andExpect(jsonPath("$.data.active").value(true))
        .andExpect(jsonPath("$.data.mustChangePassword").value(mustChange))
        .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    assertEquals(4, accounts.size());
    assertEquals("original-hash", teacher.getPasswordHash());
    assertEquals(created, teacher.getCreatedAt());
    assertEquals(3L, student.getTeacherId());
    assertEquals("原学生", student.getName());
    assertTrue(SupervisionScope.isSupervisor(teacher));
  }

  @Test void onlySchoolAdministratorsCanConvertEvenWithinTheirOwnCollege() throws Exception {
    for (User actor : java.util.List.of(administrator, teacher, student,
        user(5, Role.ADMIN, College.EDUCATION_ARTS.name())))
      convert(actor, teacher.getId()).andExpect(status().isForbidden());
    assertOriginalTeacher();
  }

  @Test void missingCsrfAndAuthenticationCannotConvert() throws Exception {
    mvc.perform(post(path(teacher.getId())).with(authentication(session(school))))
        .andExpect(status().isForbidden());
    mvc.perform(post(path(teacher.getId())).with(csrf())).andExpect(status().isUnauthorized());
    assertOriginalTeacher();
  }

  @Test void repeatedConversionsAndNonTeacherTargetsAreExplicitConflicts() throws Exception {
    convert(school, student.getId()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("TEACHER_REQUIRED"));
    convert(school, administrator.getId()).andExpect(status().isConflict());
    convert(school, school.getId()).andExpect(status().isForbidden());
    convert(school, teacher.getId()).andExpect(status().isOk());
    convert(school, teacher.getId()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("TEACHER_REQUIRED"));
    assertEquals(Role.STUDENT, student.getRole());
    assertEquals(3L, student.getTeacherId());
    assertEquals(4, accounts.size());
  }

  @Test void disabledAndUnassignedTeachersAreNotActivatedOrAssignedImplicitly() throws Exception {
    teacher.setActive(false);
    convert(school, teacher.getId()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
    assertFalse(teacher.isActive());
    teacher.setActive(true);
    teacher.updateProfile("原教师姓名", "历史专业", null, null);
    convert(school, teacher.getId()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("COLLEGE_UNASSIGNED"));
    assertNull(teacher.getCollegeCode());
    assertOriginalTeacher();
  }

  @Test void invalidCollegeAndMissingTargetsHaveVisibleErrors() throws Exception {
    teacher.updateProfile("原教师姓名", "历史专业", null, "NOT_A_COLLEGE");
    convert(school, teacher.getId()).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_COLLEGE"));
    convert(school, 999).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error.code").value("USER_NOT_FOUND"));
    assertOriginalTeacher();
  }

  @Test void lockedActorScopeOverridesTheEarlierSessionAndFilterSnapshot() throws Exception {
    var narrowed = new User("account1", "hash", Role.ADMIN, "原校管", null, null, COLLEGE, false);
    ReflectionTestUtils.setField(narrowed, "id", 1L);
    when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(narrowed));
    convert(school, teacher.getId()).andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error.code").value("COLLEGE_SCOPE_FORBIDDEN"));
    assertOriginalTeacher();
  }

  @Test void lockedTargetStateOverridesAnEarlierActiveTeacherSnapshot() throws Exception {
    var disabled = new User("account3", "hash", Role.TEACHER, "原教师姓名", "历史专业", null, COLLEGE, false);
    ReflectionTestUtils.setField(disabled, "id", 3L);
    disabled.setActive(false);
    when(users.findByIdForUpdate(3L)).thenReturn(Optional.of(disabled));
    convert(school, teacher.getId()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("ACCOUNT_INACTIVE"));
    assertOriginalTeacher();
    assertFalse(disabled.isActive());
  }

  @Test void aChangedCollegeIsRejectedAgainstTheCollegeShownInTheConfirmation() throws Exception {
    teacher.updateProfile("原教师姓名", "历史专业", null, College.EDUCATION_ARTS.name());
    convert(school, teacher.getId()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("ACCOUNT_CHANGED"));
    assertOriginalTeacher();
    assertEquals(College.EDUCATION_ARTS.name(), teacher.getCollegeCode());
    convert(school, teacher.getId(), College.EDUCATION_ARTS.name()).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.collegeCode").value(College.EDUCATION_ARTS.name()));
  }

  @Test void theExpectedCollegeIsRequiredValidatedAndCannotBeReplacedByOtherProfileFields() throws Exception {
    mvc.perform(post(path(3)).with(authentication(session(school))).with(csrf()))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    for (String body : java.util.List.of("{}", "{\"expectedCollegeCode\":null}", "{\"expectedCollegeCode\":\"  \"}"))
      mvc.perform(post(path(3)).with(authentication(session(school))).with(csrf())
          .contentType("application/json").content(body)).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    convert(school, 3, "NOT_A_COLLEGE").andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_COLLEGE"));
    mvc.perform(post(path(3)).with(authentication(session(school))).with(csrf())
        .contentType("application/json").content(json.writeValueAsBytes(Map.of("expectedCollegeCode", COLLEGE,
            "collegeCode", College.EDUCATION_ARTS.name(), "role", "ADMIN"))))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    assertOriginalTeacher();
    assertEquals(COLLEGE, teacher.getCollegeCode());
  }

  @Test void inactiveDeletedAndPasswordRestrictedActorsCannotConvert() throws Exception {
    var previous = session(school);
    school.setActive(false);
    mvc.perform(post(path(3)).with(authentication(previous)).with(csrf())).andExpect(status().isUnauthorized());
    school.setActive(true);
    school.changePassword("hash", true);
    mvc.perform(post(path(3)).with(authentication(previous)).with(csrf())).andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error.code").value("PASSWORD_CHANGE_REQUIRED"));
    accounts.remove(1L);
    mvc.perform(post(path(3)).with(authentication(previous)).with(csrf())).andExpect(status().isUnauthorized());
    assertOriginalTeacher();
  }

  @Test void anOldTeacherSessionUsesTheNewRoleOnItsNextRequestWithoutLosingItsPassword() throws Exception {
    var earlier = session(teacher);
    mvc.perform(get("/api/admin/users").param("role", "ADMIN").with(authentication(earlier)))
        .andExpect(status().isForbidden());
    convert(school, 3).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").with(authentication(earlier))).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.role").value("ADMIN"))
        .andExpect(jsonPath("$.data.collegeCode").value(COLLEGE));
    mvc.perform(get("/api/admin/users").param("role", "ADMIN").with(authentication(earlier)))
        .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("COLLEGE_SCOPE_FORBIDDEN"));
    mvc.perform(get("/api/teacher/statistics").with(authentication(earlier))).andExpect(status().isForbidden());
    assertEquals("hash", teacher.getPasswordHash());
  }

  @Test void creatingAnAdministratorWithAnExistingTeacherDoesNotSilentlyConvertIt() throws Exception {
    mvc.perform(post("/api/admin/users").with(authentication(session(school))).with(csrf())
        .contentType("application/json").content(json.writeValueAsBytes(Map.of("username", "account3",
            "name", "不可覆盖", "role", "ADMIN", "collegeCode", College.EDUCATION_ARTS.name()))))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("TEACHER_ACCOUNT_EXISTS"))
        .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("教师列表")));
    assertOriginalTeacher();
    assertEquals(COLLEGE, teacher.getCollegeCode());
  }

  @Test void aNewUsernameStillCreatesANewCollegeAdministrator() throws Exception {
    mvc.perform(post("/api/admin/users").with(authentication(session(school))).with(csrf())
        .contentType("application/json").content(json.writeValueAsBytes(Map.of("username", "new_admin", "name", "新院管",
            "role", "ADMIN", "collegeCode", COLLEGE))))
        .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value("99"))
        .andExpect(jsonPath("$.data.role").value("ADMIN"))
        .andExpect(jsonPath("$.data.mustChangePassword").value(true));
    assertEquals(5, accounts.size());
    assertEquals("initial-hash", accounts.get(99L).getPasswordHash());
    assertOriginalTeacher();
  }

  @Test void otherDuplicateAccountsKeepTheExistingErrorAndRoleInjectionStillFails() throws Exception {
    mvc.perform(post("/api/admin/users").with(authentication(session(school))).with(csrf())
        .contentType("application/json").content(json.writeValueAsBytes(Map.of("username", "account4", "name", "姓名",
            "role", "ADMIN", "collegeCode", COLLEGE))))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("USERNAME_EXISTS"));
    mvc.perform(patch("/api/admin/users/3").with(authentication(session(school))).with(csrf())
        .contentType("application/json").content(json.writeValueAsBytes(Map.of("name", "原教师姓名",
            "role", "ADMIN", "collegeCode", COLLEGE))))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    assertOriginalTeacher();
  }

  private org.springframework.test.web.servlet.ResultActions convert(User actor, long id) throws Exception {
    return convert(actor, id, COLLEGE);
  }
  private org.springframework.test.web.servlet.ResultActions convert(User actor, long id, String expectedCollege) throws Exception {
    return mvc.perform(post(path(id)).with(authentication(session(actor))).with(csrf())
        .contentType("application/json").content(json.writeValueAsBytes(Map.of("expectedCollegeCode", expectedCollege))));
  }
  private static org.springframework.security.authentication.UsernamePasswordAuthenticationToken session(User user) {
    var token = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
        CurrentUser.from(user), null, org.springframework.security.core.authority.AuthorityUtils.createAuthorityList(
            "ROLE_" + user.getRole().name()));
    token.setDetails(PasswordHasher.fingerprint(user.getPasswordHash()));
    return token;
  }
  private static String path(long id) { return "/api/admin/users/" + id + "/college-admin"; }
  private void assertOriginalTeacher() {
    assertEquals(Role.TEACHER, teacher.getRole());
    assertEquals("原教师姓名", teacher.getName());
    assertEquals("历史专业", teacher.getMajor());
    assertEquals("hash", teacher.getPasswordHash());
    assertEquals(3L, student.getTeacherId());
  }
  private User user(long id, Role role, String college) {
    var value = new User("account" + id, "hash", role, "姓名", null, null, college, false);
    ReflectionTestUtils.setField(value, "id", id);
    ReflectionTestUtils.setField(value, "createdAt", Instant.parse("2020-01-01T00:00:00Z"));
    accounts.put(id, value);
    return value;
  }
}
