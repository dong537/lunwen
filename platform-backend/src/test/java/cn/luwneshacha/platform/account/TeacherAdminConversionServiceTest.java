package cn.luwneshacha.platform.account;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.auth.PasswordHasher;
import cn.luwneshacha.platform.common.ApiException;
import cn.luwneshacha.platform.handbook.HandbookInspectionRepository;
import cn.luwneshacha.platform.submission.SubmissionRepository;
import jakarta.validation.Validation;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Real service behavior with an isolated repository; database persistence/locks have separate tests. */
class TeacherAdminConversionServiceTest {
  @Test void creatingAnAdministratorForAnExistingTeacherGivesAnExplicitNonMutatingConflict() {
    var users = mock(UserRepository.class);
    var school = user(1, Role.ADMIN, null);
    var teacher = user(2, Role.TEACHER, College.INFORMATION_ENGINEERING.name());
    teacher.updateProfile("原姓名", "原专业", null);
    teacher.changePassword("original-hash", true);
    when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(school));
    when(users.existsByUsername(teacher.getUsername())).thenReturn(true);
    when(users.findByUsername(teacher.getUsername())).thenReturn(Optional.of(teacher));
    try (var factory = Validation.buildDefaultValidatorFactory()) {
      var service = new UserService(users, new PasswordHasher(), factory.getValidator(), new AdminScope(users),
          mock(MajorService.class), mock(SubmissionRepository.class), mock(HandbookInspectionRepository.class),
          mock(MajorAssignmentLock.class));
      var error = assertThrows(ApiException.class, () -> service.create(CurrentUser.from(school),
          new UserService.CreateUser(teacher.getUsername(), "不可覆盖", Role.ADMIN, null, null,
              College.EDUCATION_ARTS.name(), null)));
      assertEquals(409, error.status().value());
      assertEquals("TEACHER_ACCOUNT_EXISTS", error.code());
      assertTrue(error.getMessage().contains("教师列表"));
      assertEquals(Role.TEACHER, teacher.getRole());
      assertEquals("原姓名", teacher.getName());
      assertEquals("原专业", teacher.getMajor());
      assertEquals("original-hash", teacher.getPasswordHash());
      assertTrue(teacher.isMustChangePassword());
      assertEquals(College.INFORMATION_ENGINEERING.name(), teacher.getCollegeCode());
      verify(users, never()).saveAndFlush(any());
    }
  }

  private static User user(long id, Role role, String college) {
    var user = new User("account" + id, "hash", role, "姓名", null, null, college, false);
    ReflectionTestUtils.setField(user, "id", id);
    return user;
  }
}
