# MCP 功能开放本地全栈验收报告

> 验收时间：2026-12-09
>
> 实施计划：[MCP功能开放实施计划.md](MCP功能开放实施计划.md)
>
> 需求基线：[需求文档-MCP功能开放.md](../12.6/需求文档-MCP功能开放.md)

---

## 1. 交付实现清单

### 1.1 后端（`platform-backend`）

- **数据库迁移**：[V9__mcp_api_keys.sql](../../../platform-backend/src/main/resources/db/migration/V9__mcp_api_keys.sql) 新增 `mcp_api_key` 表（明文存储 `api_key` 支持用户二次查看与复制，按 `user_id` 建索引并配置 `ON DELETE CASCADE`）。
- **API Key 管理与安全策略**：
  - [McpApiKey.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpApiKey.java)、[McpApiKeyRepository.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpApiKeyRepository.java)、[McpAccessPolicy.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpAccessPolicy.java)
  - [McpApiKeyService.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpApiKeyService.java)、[McpApiKeyController.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpApiKeyController.java)（`/api/mcp-keys`，单用户上限 10 个，实体与 DTO `toString()` 均对密钥脱敏）
  - [UserService.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/account/UserService.java) 集成事务内密钥清理：管理员停用（`setActive(..., false)`）、删除（含关联转停用与物理删除）及重置密码（`resetPassword`）自动清空用户全部 Key；教师转学院管理员（`makeCollegeAdmin`）与用户主动修改密码（`AuthService.changePassword`）均保留现有 Key。
- **集中式 MCP 提示词目录**：
  - [mcp-prompts.yml](../../../platform-backend/src/main/resources/mcp-prompts.yml) 集中维护全部角色指令（`instructions`）、9 个工具的名称/描述/参数说明（`tools`）、上传下载操作指引（`hints`）、不可下载细分原因、状态标签与错误提示。
  - [McpPrompts.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpPrompts.java) 启动加载并强校验所有字段非空。
- **双安全链与 Streamable HTTP MCP 协议层**：
  - [McpSecurityConfig.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpSecurityConfig.java) 与 [McpApiKeyAuthFilter.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpApiKeyAuthFilter.java)：`@Order(1)` 无状态安全链匹配 `/api/mcp/**`，仅校验 `Authorization: Bearer <API_KEY>` 并忽略浏览器 Session Cookie，实时核验账号启用状态、改密状态与角色资格，节流更新 `last_used_at`。
  - [SecurityConfig.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/auth/SecurityConfig.java)：Web 安全链设为 `@Order(2)`，放行 `/api/mcp-keys/**` 给学生、教师及管理员角色（业务层拦截校级管理员）。
  - [McpStreamableController.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpStreamableController.java)：支持 `POST /api/mcp`（`initialize`、`notifications/*`、`ping`、`tools/list`、`tools/call`、JSON-RPC 批处理及未知字段容错）、`GET /api/mcp -> 405 (Allow: POST)`、`DELETE /api/mcp -> 204`。
- **业务适配与 9 个工具**：
  - [SubmissionService.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/submission/SubmissionService.java) 新增与浏览器 `TRANSFER_MODE` 解耦的 `createMcpUpload`、`completeMcpUpload`、`prepareMcpDownloadUrl`。
  - [McpToolService.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpToolService.java) 与 [McpToolRegistry.java](../../../platform-backend/src/main/java/cn/luwneshacha/platform/mcp/McpToolRegistry.java) 实现学生端 5 个工具与导师/学院管理员端 6 个工具的动态隔离与调用校验。

### 1.2 前端与网关（`frontend`）

- [nginx.conf](../../../frontend/nginx.conf)：为 `location = /api/mcp` 配置 `proxy_buffering off;` 及长超时转发。
- [contracts.ts](../../../frontend/src/shared/api/contracts.ts) 与 [api.ts](../../../frontend/src/features/auth/api.ts)：新增 `McpApiKey` 类型及 `/api/mcp-keys` 请求封装。
- [McpAccessCard.tsx](../../../frontend/src/features/auth/McpAccessCard.tsx) 与 [AuthPages.tsx](../../../frontend/src/features/auth/AuthPages.tsx)：在个人信息页新增“MCP 访问密钥”模块，支持接入地址与配置示例复制、新建密钥、列表中二次查看/隐藏与复制明文密钥、二次确认删除；校级管理员隐藏该模块。

---

## 2. 自动化测试验证结果

1. **后端完整测试套件**（Testcontainers 真实 PostgreSQL 16）：
   - `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home mvn -B -f platform-backend/pom.xml verify -DargLine="-Dnet.bytebuddy.experimental=true"`
   - 结果：**484 个测试全部通过（0 失败，0 错误，0 跳过）**，包含新增的 [McpPromptsTest.java](../../../platform-backend/src/test/java/cn/luwneshacha/platform/mcp/McpPromptsTest.java)、[McpApiKeyIntegrationTest.java](../../../platform-backend/src/test/java/cn/luwneshacha/platform/mcp/McpApiKeyIntegrationTest.java) 与 [McpProtocolAndToolsIntegrationTest.java](../../../platform-backend/src/test/java/cn/luwneshacha/platform/mcp/McpProtocolAndToolsIntegrationTest.java)。
2. **前端校验与单元测试**：
   - `npm run typecheck`：通过（0 错误）。
   - `npm run test:unit`：**4 个测试文件 31 个测试全部通过**（含 [McpAccessCard.test.tsx](../../../frontend/src/features/auth/McpAccessCard.test.tsx) 的校级管理员隐藏、学生/学院管理员展示、创建密钥、二次查看/隐藏明文及确认删除）。
   - `npm run build`：Vite 生产构建通过。
   - Prettier 检查：修改涉及的前端文件全部通过格式校验。

---

## 3. 本地 Docker 全栈与子智能体真实 E2E 验收

通过 `SESSION_COOKIE_SECURE=false PLATFORM_HTTP_PORT=18090 docker compose up -d --build --wait` 在本地启动完整四容器栈（PostgreSQL 16、审核引擎 `backend`、平台 `platform`、前端网关 `frontend`），连接真实 COS 私有桶与 LibreOffice 审核引擎完成以下验收：

1. **账号规则与 Web Key 管理验收**：
   - 校级管理员访问 `/api/mcp-keys` 被拒（`403 MCP_ROLE_FORBIDDEN`）。
   - 首次登录未改密的教师 `e2e_teacher_a_1209` 访问 `/api/mcp-keys` 被拒（`403 PASSWORD_CHANGE_REQUIRED`）；改密后可正常创建 Key、二次 `GET /api/mcp-keys` 正常返回完整明文 Key，且自主再次修改密码后已有 Key 保持有效。
   - 教师 `e2e_col_admin_b_1209` 创建 Key 并绑定学生 `e2e_stu_b_1209` 后被校级管理员升任为信息科学与工程学院管理员，原有 Key 保留有效。
2. **学生子智能体（`Student MCP E2E Tester`）真实 MCP 闭环**：
   - 协议与鉴权：无 Key 返回 `401`、`GET /api/mcp` 返回 `405`、`initialize` 握手返回学生指令、`notifications/initialized` 返回 `202`、`tools/list` 仅返回 5 个学生工具。
   - 越权与异常拦截：调用导师工具 `list_guided_students` 返回 `isError: true (MCP_TOOL_FORBIDDEN)`；提交 `课程论文.md` 被拒（`INVALID_FILE_TYPE`）；未上传 COS 直接确认返回 `UPLOAD_NOT_FOUND` 中文提示。
   - 真实上传与审核：以 `课程论文_排版结果.docx`（`1,076,611` 字节）调用 `create_thesis_upload` -> 本地 `curl` 二进制 `PUT` 直传 COS -> `complete_thesis_upload` 入队；审核中请求 `marked` 返回 `FILE_NOT_AVAILABLE` 明确中文提示；轮询至 `SUCCESS`（`submissionId="2"`、`problemCount=2`）后，成功获取并下载 `original`（`1,076,611` 字节）、`marked`（`1,018,813` 字节）、`report`（`10,909` 字节）三份有效 OOXML `.docx` 文件。
3. **导师与学院管理员子智能体（`Supervisor MCP E2E Tester`）真实 MCP 闭环**：
   - 普通教师 `e2e_teacher_a_1209`：`tools/list` 仅返回 6 个导师工具；跨角色调 `create_thesis_upload` 被拒；`list_guided_students` 准确查出学生 `e2e_stu_s1_1209` 的 `successSubmissionCount: 1`、`latestProblemCount: 2` 及最近提交时间；成功拉取学生提交列表、详情及批注稿/检查报告；`list_college_majors` 返回本院已启用专业；`create_guided_student` 创建 `e2e_stu_new_1209`（未提交统计返回 `successSubmissionCount: 0`、时间与问题数为 `null`）；重复创建已存在学号 `e2e_stu_b_1209` 被拒且不转移原指导关系。
   - 学院管理员 `e2e_col_admin_b_1209`：使用升任前创建的 Key 仍可正常接入且仅看到 6 个导师工具；`list_guided_students` 仅返回本人名下学生 `e2e_stu_b_1209`，无法查看同院其他教师名下学生及提交记录/下载链接。
4. **管理员安全联动失效验收**：
   - 校级管理员重置学生 `e2e_stu_s1_1209` 密码并停用教师 `e2e_teacher_a_1209` 后，两者原 API Key 调用 `POST /api/mcp` 均立即返回 HTTP `401 (INVALID_API_KEY)`。
