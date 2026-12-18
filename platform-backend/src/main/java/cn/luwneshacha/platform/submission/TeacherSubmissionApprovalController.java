package cn.luwneshacha.platform.submission;

import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PathVariable;

@RestController
@RequestMapping("/api/teacher/submissions")
public class TeacherSubmissionApprovalController {
  private final SubmissionService submissions;

  public TeacherSubmissionApprovalController(SubmissionService submissions) {
    this.submissions = submissions;
  }

  @PutMapping("/{id}/approval")
  @ResponseStatus(HttpStatus.OK)
  public ApiResponse<SubmissionView> setApproval(@AuthenticationPrincipal CurrentUser user,
      @PathVariable long id, @Valid @RequestBody ApprovalRequest input) {
    return ApiResponse.ok(submissions.setTeacherApproval(user, id, input.approved()));
  }

  public record ApprovalRequest(@NotNull Boolean approved) {}
}
