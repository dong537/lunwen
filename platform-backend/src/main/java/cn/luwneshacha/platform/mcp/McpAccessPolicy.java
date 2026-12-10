package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.account.Role;
import cn.luwneshacha.platform.account.SupervisionScope;
import cn.luwneshacha.platform.account.User;
import cn.luwneshacha.platform.common.ApiException;
import org.springframework.http.HttpStatus;

public final class McpAccessPolicy {
  private McpAccessPolicy() {}

  public static boolean canUseMcp(User user) {
    return user != null && (user.getRole() == Role.STUDENT || SupervisionScope.isSupervisor(user));
  }

  public static boolean isSupervisor(User user) {
    return user != null && SupervisionScope.isSupervisor(user);
  }

  public static User requireEligibleUser(User user) {
    if (user == null) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请先登录");
    }
    if (!user.isActive()) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_DISABLED", "账号已被停用，无法使用 MCP 功能");
    }
    if (user.isMustChangePassword()) {
      throw new ApiException(HttpStatus.FORBIDDEN, "PASSWORD_CHANGE_REQUIRED", "请先在网页端修改初始密码后再使用 MCP 功能");
    }
    if (!canUseMcp(user)) {
      throw new ApiException(HttpStatus.FORBIDDEN, "MCP_ROLE_FORBIDDEN", "校级管理员账号不开放 MCP 功能");
    }
    return user;
  }
}
