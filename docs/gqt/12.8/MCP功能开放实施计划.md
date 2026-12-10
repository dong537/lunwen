# MCP 功能开放实施计划

> 状态：已完成并通过本地 E2E 验收（详见 [MCP功能开放验收报告.md](MCP功能开放验收报告.md)）。
>
> 需求基线：[需求文档-MCP功能开放.md](../12.6/需求文档-MCP功能开放.md)
>
> 涉及范围：`platform-backend`、`frontend`、`frontend/nginx.conf`、`docs`。

---

## 0. 核心结论与技术路线摘要

1. **单一入口与协议选型**：对外暴露单一远端 **Streamable HTTP MCP** 入口 `POST /api/mcp`（辅以 `GET/DELETE /api/mcp` 规范响应）。复用现有 `/api/*` 反向代理链路（Vite / 前端 Nginx / Caddy），无需额外开放端口。
2. **协议层实现路线（推荐轻量无状态 Spring MVC 原生实现）**：所有本期 MCP 工具均为百毫秒级同步元数据读写或预签名签发，无需服务端长连接主动推送。采用 **无状态（Stateless）Streamable HTTP JSON-RPC 2.0** 模式直接构建于现有 Spring MVC 之上，天然支持**按当前 API Key 身份动态过滤 `tools/list`**（学生与导师工具集彻底隔离），避免官方 Java MCP SDK 全局静态工具注册表难以按请求身份隔离工具列表的问题，且零额外 WebFlux/响应式依赖冲突。
3. **独立安全过滤链**：在 Spring Security 中为 `/api/mcp` 配置高优先级 `@Order(1)` 无状态 `SecurityFilterChain`（禁用 Session 与 CSRF，仅认 `Authorization: Bearer <API_KEY>`），避免与网页端 Cookie 会话混用；网页端密钥管理接口 `/api/mcp-keys` 继续走现有 Session + CSRF 安全链。
4. **零字节中转的文件交互**：100% 复用现有腾讯云 COS 预签名直传/直下基础设施（`CosPresigner` + `SubmissionService` 的上传预留、`HEAD` 校验与下载预签名能力），平台服务器不承载 `.docx` 文件字节流。
5. **业务逻辑高复用**：学生上传/确认/列表/详情/下载、导师查名下学生/查学生提交/查启用专业/新增指导学生等核心逻辑在 `SubmissionService`、`UserService`、`MajorService` 与 `SupervisionScope` 中均已具备成熟实现与事务锁保护，MCP 层仅做**协议适配、角色工具裁剪、语义化提示增强（如下载不可用具体原因、本地 `curl PUT` 上传指引）**。

---

## 1. 已确认的关键架构决策

以下 5 项核心架构决策与补充要求已讨论拍板，作为本次实施的严格准绳：

| 议题 | 已确认方案 | 补充约定与约束 |
| :--- | :--- | :--- |
| **1. MCP 协议层实现** | **Spring MVC 原生无状态 Streamable HTTP 处理器**（纯 Java 21 + Jackson） | 按 API Key 实时身份动态过滤 `tools/list` 并校验 `tools/call`，兼容 `2025-11-25` / `2025-06-18` / `2025-03-26` / `2024-11-05` 协商。 |
| **2. MCP 接入路径** | **`/api/mcp`**（完整地址如 `https://域名/api/mcp`） | 复用 Vite 与 `frontend/nginx.conf` 的 `/api/` 转发链路，`nginx.conf` 为 `/api/mcp` 补充 `proxy_buffering off;`。 |
| **3. 文件票据与 `TRANSFER_MODE` 关系** | **MCP 固定走 `ObjectPresigner`（COS 预签名 URL）**，与浏览器 `TRANSFER_MODE` 解耦 | 本地 Agent 使用原始二进制 `PUT` / `GET` 直连 COS，不受浏览器 CORS 或 `proxy` 回退模式影响。 |
| **4. 密钥存储、二次查看与改密策略** | **数据库明文存储**；前端支持**二次查看/复制明文**；用户**自主改密保留** API Key | 管理员停用、删除账号或重置密码时同一事务清空全部 Key；教师设为学院管理员时保留。Java DTO/实体 `toString()` 仍脱敏 `[REDACTED]`。 |
| **5. 提示词管理与统计/配额** | **`mcp-prompts.yml` + `McpPrompts` 集中维护所有 MCP 提示词**；上限 **10 个/人** | 严禁提示词散落各个 Java 类中；未成功提交学生的 `successSubmissionCount` 返回 `0`，时间与问题数返回 `null`。 |

---

## 2. 总体架构设计

### 2.1 请求拓扑与文件数据流

```text
┌──────────────────────────┐
│ 本地写作环境 AI Agent     │  1. JSON-RPC 2.0 (POST /api/mcp)
│ (Claude Code / Cursor 等)│ ───────────────────────────────────┐
└───────────┬──────────────┘  Authorization: Bearer tpk_xxx     │
            │                                                   ▼
            │                                    ┌─────────────────────────────┐
            │                                    │ Caddy / 前端 Nginx (/api/*) │
            │                                    └──────────────┬──────────────┘
            │                                                   │
            │ 2. 本地直接 HTTP PUT 上传 .docx                    ▼
            │    本地直接 HTTP GET 下载结果文件   ┌─────────────────────────────┐
            │    (文件字节不经过平台服务器)        │      platform-backend       │
            │                                    │  - McpApiKeyAuthFilter      │
            │                                    │  - McpStreamableController  │
            │                                    │  - McpToolRegistry (按角色) │
            ▼                                    │  - 复用 Submission/UserSvc  │
┌──────────────────────────┐                     └──────┬───────────────┬──────┘
│    腾讯云 COS 私有桶      │ ◄── 3. HEAD 校验 / 预签名 ─┘               │
└──────────────────────────┘                                            ▼
                                                                 ┌──────────────┐
                                                                 │ PostgreSQL   │
                                                                 │ + mcp_api_key│
                                                                 └──────────────┘
```

### 2.2 双安全过滤链设计（Spring Security）

为杜绝浏览器 Cookie 会话与 API Key 鉴权互相干扰，将 `SecurityConfig` 拆分为两条隔离的过滤链：

1. **MCP 专用过滤链（`@Order(1)`，仅匹配 `/api/mcp`）**
   - `sessionManagement(STATELESS)` + `csrf(disable)` + `requestCache(disable)`：完全忽略请求中的 `JSESSIONID` Cookie，绝不创建 HTTP Session。
   - `McpApiKeyAuthFilter`：
     1. 提取 `Authorization: Bearer <rawKey>`，格式不符或缺失直接返回 `401`（附规范 JSON 错误体）。
     2. 通过 `mcp_api_key.api_key` 精确查询密钥并关联读取 `sys_user` 当前最新状态。
     3. 实时核验账号状态（与 `SessionGuardFilter` 保持同等安全水位）：
        - `user.isActive() == false` → `401 ACCOUNT_DISABLED`（“账号已被停用，无法使用 MCP 功能”）
        - `user.isMustChangePassword() == true` → `403 PASSWORD_CHANGE_REQUIRED`（“请先登录网页端修改初始密码后再使用 MCP”）
        - `user.getRole() == Role.ADMIN && user.getCollegeCode() == null`（校级管理员）→ `403 MCP_ROLE_FORBIDDEN`（“校级管理员账号不开放 MCP 功能”）
     4. 节流更新 `last_used_at`（例如距离上次更新超过 60 秒或首次使用时异步/短事务更新，避免高频工具调用产生行锁争用）。
2. **Web 平台过滤链（`@Order(2)`，现有默认链）**
   - 保持现有 Cookie Session + `SessionGuardFilter` + CSRF 机制不变。
   - 新增 `/api/mcp-keys` 及 `/api/mcp-keys/{id}` 权限规则：允许 `STUDENT`、`TEACHER`、学院 `ADMIN` 访问，业务层通过 `McpAccessPolicy.requireWebKeyManager(user)` 二次拦截校级管理员（`role == ADMIN && collegeCode == null`）。

---

## 3. 数据库与密钥安全设计

### 3.1 Flyway 迁移脚本（`V9__mcp_api_keys.sql`）

当前最新迁移版本为 `V8__handbook_inspections.sql`，本次新增 `V9__mcp_api_keys.sql`：

```sql
CREATE TABLE mcp_api_key (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT       NOT NULL REFERENCES sys_user(id) ON DELETE CASCADE,
    name            VARCHAR(64)  NOT NULL,
    api_key         VARCHAR(64)  NOT NULL UNIQUE,
    last_used_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_mcp_api_key_user_id ON mcp_api_key(user_id, created_at DESC);
```

### 3.2 密钥格式与存储规范

- **生成规则**：固定前缀 `tpk_`（Thesis Platform Key）+ `SecureRandom` 生成 32 字节随机数（Base64URL 无填充编码，总长 47 字符，熵值 256 bit）。
- **明文存储与二次查看**：按已确认方案，`api_key` 字段明文存储在数据库，供用户本人在网页端密钥列表中**随时二次查看与复制**；前端列表默认展示掩码前缀（如 `tpk_8fK2m9...`），点击“查看/隐藏”可展开完整明文。
- **配额限制**：单用户最多同时持有 **10 个**有效 API Key，超出时提示先删除不再使用的旧密钥。
- **日志脱敏**：Java 实体与 Record/DTO 统一重写 `toString()`，对 `apiKey` 与预签名 `url` 做 `[REDACTED]` 处理，严禁写入应用日志。

### 3.3 账号生命周期安全联动

| 触发动作 | 代码切入点 | 联动行为 | 需求符合性 |
| :--- | :--- | :--- | :--- |
| 用户手动删除密钥 | `McpApiKeyService.delete(user, keyId)` | 校验 `user_id` 归属后物理删除记录 | 删除后使用该密钥的 Agent 立即 `401` 失效 |
| 用户主动修改密码 | `AuthService.changePassword(...)` | **保留** `mcp_api_key` 记录 | 用户日常自主改密不断连本地 Agent |
| 管理员停用账号 | `UserService.setActive(admin, id, false)` | 同一事务内执行 `mcpApiKeys.deleteByUserId(id)` | 停用后已有 Key 永久失效（即使后续重新启用也须重新建 Key） |
| 管理员删除账号 | `UserService.delete(admin, id)` | 物理删除触发 `ON DELETE CASCADE`；转停用分支显式执行 `deleteByUserId(id)` | 无论彻底删除还是转停用保留历史，旧 Key 全部失效 |
| 管理员重置密码 | `UserService.resetPassword(admin, id)` | 同一事务内执行 `mcpApiKeys.deleteByUserId(id)` | 覆盖学生（不强制改密）与教师（强制改密），旧 Key 立即全部失效 |
| 教师设为学院管理员 | `UserService.makeCollegeAdmin(admin, id, req)` | **不清理** `mcp_api_key` | 原有指导关系与已创建的 API Key 继续无缝有效，权限仍为导师范围 |

### 3.4 MCP 提示词集中维护规范

- **单一真相来源**：所有 MCP 系统指令（`instructions.student`、`instructions.supervisor`）、9 个工具的名称/描述/参数说明（`tools.<toolName>`）、上传下载行动指引与统一中文错误提示（`hints.*`）全部集中配置在 `platform-backend/src/main/resources/mcp-prompts.yml`。
- **启动强校验**：通过 `McpPrompts` 配置组件在应用启动阶段读取并校验全部字段非空，严禁将 MCP 提示词分散硬编码在各业务或协议 Java 类中。

---

## 4. Streamable HTTP MCP 协议与工具契约设计

### 4.1 Streamable HTTP 端点行为规范（`/api/mcp`）

遵循 MCP Streamable HTTP 规范（兼容 `2025-06-18`、`2025-03-26` 及向后兼容客户端 `2024-11-05` 握手）：

- **`POST /api/mcp`**（主入口，接收 JSON-RPC 2.0 单条请求或批处理数组）：
  - **支持方法**：
    - `initialize`：协商 `protocolVersion`，返回 `capabilities: { "tools": { "listChanged": false } }` 与 `serverInfo: { "name": "thesis-audit-mcp", "version": "1.0.0" }` 及角色使用说明 `instructions`。
    - `notifications/initialized`、`notifications/cancelled` 等通知：无 `id`，返回 HTTP `202 Accepted`（空响应体）。
    - `ping`：返回 `{}`。
    - `tools/list`：**按当前 API Key 所属用户的实时身份**，仅返回该角色可见的工具定义（JSON Schema）。
    - `tools/call`：校验当前用户是否有权调用目标工具（跨角色调用未开放工具直接返回权限拒绝），执行业务并返回标准 `CallToolResult`（`content: [{ type: "text", text: JSON }]` + `structuredContent` + `isError`）。
  - **响应类型**：直接返回 `200 OK` + `Content-Type: application/json; charset=utf-8`（符合 Streamable HTTP 对同步响应的标准约定，所有主流客户端如 Claude Code、Cursor、Windsurf、Cline、Cherry Studio、MCP Inspector 均原生支持）。
- **`GET /api/mcp`**：无状态模式下无需服务端独立 SSE 推送流，按规范返回 `405 Method Not Allowed`（`Allow: POST`）。
- **`DELETE /api/mcp`**：无服务端会话需销毁，返回 `204 No Content`（或 `405`），兼容客户端退出清理逻辑。
- **错误分层规范**：
  - 鉴权失败 / 账号停用 / 需先改密 / 校级管理员禁入 → HTTP `401` / `403`。
  - JSON 解析失败 / 非法 JSON-RPC 方法 / 参数结构缺失 → JSON-RPC 标准错误码（`-32700` / `-32601` / `-32602`）。
  - 业务规则拦截（如文件未上传完、大小不一致、非本人名下学生、学号已存在、审核未完成暂不可下载批注稿）→ 返回 `CallToolResult` 中 `isError: true` 且附带**清晰的中文错误原因与下一步操作建议**，方便大模型直接向用户解释或自我纠错。

---

### 4.2 角色工具矩阵与严格隔离

| 工具名称 | 学生 (`STUDENT`) | 普通教师 (`TEACHER`) | 学院管理员 (`ADMIN` + 有学院) | 校级管理员 (`ADMIN` + 无学院) | 底层复用服务方法 |
| :--- | :---: | :---: | :---: | :---: | :--- |
| `create_thesis_upload` | 开放 | 不可见/拒绝 | 不可见/拒绝 | 拒绝接入 | `SubmissionService.createUpload` |
| `complete_thesis_upload` | 开放 | 不可见/拒绝 | 不可见/拒绝 | 拒绝接入 | `SubmissionService.completeUpload` |
| `list_my_submissions` | 开放 | 不可见/拒绝 | 不可见/拒绝 | 拒绝接入 | `SubmissionService.mine` |
| `list_guided_students` | 不可见/拒绝 | 开放 | 开放（限本院本人指导） | 拒绝接入 | `SubmissionService.students` |
| `list_student_submissions` | 不可见/拒绝 | 开放 | 开放（限本院本人指导） | 拒绝接入 | `SubmissionService.student` + `studentSubmissions` |
| `list_college_majors` | 不可见/拒绝 | 开放 | 开放（限本院已启用） | 拒绝接入 | `MajorService.teacherMajors` |
| `create_guided_student` | 不可见/拒绝 | 开放 | 开放（自动归属本院本人） | 拒绝接入 | `UserService.createStudent` |
| `get_submission_detail` | 开放（仅本人） | 开放（仅名下学生） | 开放（仅本院名下学生） | 拒绝接入 | `SubmissionService.detail` |
| `get_submission_download_url` | 开放（仅本人） | 开放（仅名下学生） | 开放（仅本院名下学生） | 拒绝接入 | `SubmissionService.prepareDownloadUrl` |

> **边界核对**：合订手册（`/api/handbook-inspections`）、教师统计看板（`/api/teacher/statistics`）、Excel 导入（`/api/*/imports`）、管理后台（`/api/admin/**`）均**不注册任何 MCP 工具**。

---

### 4.3 各工具详细输入输出与边界细节

#### （一）学生专属工具

1. **`create_thesis_upload`（申请论文上传票据 URL）**
   - **入参**：
     - `filename`（string，必填）：本地文件名，须以 `.docx` 结尾，1–255 字符。
     - `fileSize`（integer，必填）：本地 `.docx` 文件精确字节大小（`1` ~ `52428800`，即最大 50MiB，与网页端一致）。
   - **出参**：
     - `submissionId`：预留的提交记录 ID
     - `uploadUrl`：短期有效的 COS 预签名 `PUT` URL
     - `method`：`"PUT"`
     - `requiredHeaders`：`{ "Content-Type": "application/vnd.openxmlformats-officedocument.wordprocessingml.document" }`（注：`CosPresigner` 同时签名了 `Content-Length`，本地发送二进制 `PUT` 时实际字节数须与 `fileSize` 完全一致）
     - `expiresAt`：票据过期时间（ISO-8601）
     - `nextStepHint`：明确提示 Agent 使用原始二进制流 `PUT`（如 `curl -fSL -X PUT -H "Content-Type: ..." --upload-file "<本地路径>" "<uploadUrl>"`，切勿使用 `multipart/form-data`），上传返回 200 后必须调用 `complete_thesis_upload` 才会进入审核队列。

2. **`complete_thesis_upload`（确认论文上传完成并排队审核）**
   - **入参**：`submissionId`（string/integer，必填）。
   - **校验与行为**：
     - 仅限学生本人预留记录；已确认入队或审核中的记录幂等返回当前状态。
     - 服务端通过 COS `HEAD` 核验对象实际存在、字节大小与申报 `fileSize` 完全一致、`Content-Type` 为 DOCX：
       - 未上传 → 返回中文错误：“未检测到已上传的文件，请先将本地 .docx 文件 PUT 上传至票据 URL 后再确认”
       - 超时过期 → 返回中文错误：“上传票据已超时失效，请重新获取上传票据”
       - 大小或类型不符 → 自动标记失败并清理 COS 残留对象，返回中文错误：“实际上传文件大小/类型与申报信息不一致，请核对本地文件后重新发起上传”
   - **出参**：`submissionId`、`submissionNumber`（第几次提交）、`status`（`"PENDING"`）、`statusLabel`（`"排队中"`）、`createdAt`。

3. **`list_my_submissions`（分页查看本人论文提交列表）**
   - **入参**：`page`（integer，默认 `1`）、`size`（integer，默认 `20`，范围 `1..100`）。
   - **出参**：`items`（按提交时间倒序）、`total`、`page`、`size`。
     - 单条字段：`submissionId`、`submissionNumber`、`originalFilename`、`fileSize`、`status`、`statusLabel`（区分 `uploadReserved=true` 为 `"待上传确认"`，正式入队 `PENDING` 为 `"排队中"`，`PROCESSING` 为 `"审核中"`，`SUCCESS` 为 `"审核成功"`，`FAILED` 为 `"审核失败"`）、`problemCount`（仅审核成功时返回整数，否则 `null`）、`createdAt`、`finishedAt`。无记录时返回空数组 `[]`。

#### （二）教师 / 学院管理员专属工具

4. **`list_guided_students`（查看本人指导学生列表与进度概况）**
   - **入参**：`query`（string，选填，按学号或姓名模糊搜索，<=100 字）、`page`（默认 `1`）、`size`（默认 `20`，`1..100`）。
   - **数据边界**：严格过滤 `teacher_id = 当前用户 ID`；若当前用户为学院管理员（`role == ADMIN`），额外强制 `student.college_code = actor.college_code`。
   - **出参**：`items`、`total`、`page`、`size`。
     - 单条字段：`studentId`、`username`（学号）、`name`（姓名）、`major`（专业）、`grade`（入学年级）、`successSubmissionCount`（审核成功次数；若尚未成功提交过，按需求 4.3.1 约定，可将未成功提交学生的统计项返回 `0` / `null` 并在字段说明中明确，详见第 7 节微调确认项）、`lastSuccessSubmittedAt`（最近一次成功提交时间，未成功提交为 `null`）、`latestProblemCount`（最近一次成功审核问题数，未成功提交为 `null`）。

5. **`list_student_submissions`（查看指定名下学生的提交列表）**
   - **入参**：`studentId`（string/integer，必填）、`page`（默认 `1`）、`size`（默认 `20`，`1..100`）。
   - **权限校验**：通过 `SupervisionScope.ownsStudent(actor, student)` 校验；目标不存在或不属于当前导师名下（含已转给其他导师、或跨学院）统一拒绝并提示“目标学生不存在或不在您的指导名单内，无权访问”。
   - **出参**：
     - `student`：`{ studentId, username, name, major, grade }`
     - `submissions`：`{ items, total, page, size }`（字段同 `list_my_submissions`，按时间倒序）。

6. **`list_college_majors`（查询当前导师所属学院的已启用专业列表）**
   - **入参**：无。
   - **行为**：返回当前导师所属学院全部 `active = true` 的标准专业名称列表；若当前导师尚未分配学院，返回明确提示：“当前教师账号尚未分配所属学院，请联系校级管理员补录学院”。

7. **`create_guided_student`（添加新指导学生）**
   - **入参**：
     - `username`（string，必填）：学号，`3–32` 位字母、数字或下划线。
     - `name`（string，必填）：学生姓名，`1–64` 字符。
     - `grade`（integer，必填）：四位入学年份（`2000–2100`）。
     - `major`（string，选填）：专业名称；填写时必须属于当前导师所属学院已启用专业。
   - **行为与异常限制**：
     - 完全复用 `UserService.createStudent`（含 `MajorAssignmentLock` 读写锁保护，防止与专业改名并发竞态）。
     - 自动继承当前导师所属学校与学院，指导教师固定绑定为当前导师，角色为 `STUDENT`，初始密码为 `123456`，`mustChangePassword = false`。
     - 导师未分配学院 → 拒绝并提示：“当前教师账号尚未分配所属学院，无法新增学生，请联系校级管理员补录学院”。
     - 学号已存在 → 拒绝并提示：“该学号账号已存在，不能重复创建，也不会覆盖或转移已有学生指导关系”。

#### （三）学生与导师共享工具（内部按身份严格隔离数据边界）

8. **`get_submission_detail`（查看指定论文提交详情）**
   - **入参**：`submissionId`（string/integer，必填）。
   - **数据边界**：学生仅限本人记录；导师/学院管理员仅限当前本人指导（且同院）学生的记录；指导关系转移后原导师立即无权访问。
   - **出参**：
     - 基础信息：`submissionId`、`studentId`、`submissionNumber`、`originalFilename`、`fileSize`、`status`、`statusLabel`、`createdAt`、`startedAt`、`finishedAt`
     - 审核结果：`problemCount`（总问题数）、`byScope`（各章节/模块问题数量分布，如封面、目录、正文、参考文献等）、`errorMessage`（审核失败原因）
     - 文件可下载标识：`files`:
       - `original`: `{ downloadable: boolean, reasonIfUnavailable: string | null }`
       - `marked`: `{ downloadable: boolean, reasonIfUnavailable: string | null }`
       - `report`: `{ downloadable: boolean, reasonIfUnavailable: string | null }`

9. **`get_submission_download_url`（获取论文或审核结果文件的临时下载票据 URL）**
   - **入参**：
     - `submissionId`（string/integer，必填）
     - `kind`（enum，必填）：`"original"`（原始论文） | `"marked"`（带批注论文） | `"report"`（汇总检查报告）
   - **细化中文不可用提示**（增强现有 `SubmissionService.requireDownloadable` 的笼统提示）：
     - `uploadReserved == true` → “该次提交尚未完成文件上传确认，暂不可下载文件”
     - `status == FAILED` → “该次提交审核失败，相关文件已按系统策略清理，无法下载”
     - `kind == "marked"` 且 `status` 为排队/审核中 → “论文当前正在排队或审核中，仅在审核成功后可下载带批注论文”
     - `kind == "report"` 且 `status` 为排队/审核中 → “论文当前正在排队或审核中，仅在审核成功后可下载汇总报告”
     - `kind == "report"` 且 `status == SUCCESS && !reportAvailable` → “该次历史提交未生成汇总报告文件，如需获取汇总报告请重新提交论文审核”
   - **出参**：`downloadUrl`（短期预签名 `GET` URL）、`recommendedFilename`（如 `论文.marked.docx` / `论文.report.docx`）、`kind`、`expiresAt`、`downloadHint`（提示 Agent 使用 `curl -fSL "<downloadUrl>" -o "<本地保存路径>"` 下载）。

---

## 5. 网页端“个人信息页”API Key 管理设计

### 5.1 后端 REST 接口（供网页端调用，归属现有 Session + CSRF 保护）

| 方法与路径 | 权限范围 | 说明 |
| :--- | :--- | :--- |
| `GET /api/mcp-keys` | 学生、教师、学院管理员 | 查询本人名下密钥列表（返回 `id`、`name`、`apiKey`、`keyPrefix`、`createdAt`、`lastUsedAt`），`Cache-Control: no-store` |
| `POST /api/mcp-keys` | 学生、教师、学院管理员 | 入参 `{ name }`（1–64 字符）；返回新建密钥元数据与完整 `apiKey`，`Cache-Control: no-store` |
| `DELETE /api/mcp-keys/{id}` | 学生、教师、学院管理员 | 删除本人名下指定密钥；非本人或不存在返回 `404` |

### 5.2 前端交互设计（`frontend/src/features/auth/AuthPages.tsx`）

在 `ProfilePage` 的“账号详情”卡片下方新增 **“MCP 访问密钥”** 卡片：

1. **可见性控制**：
   - 判断条件：`const canUseMcp = user.role === 'STUDENT' || canGuideStudents(user)`（即 `STUDENT`、`TEACHER`、有 `collegeCode` 的学院 `ADMIN` 展示；无 `collegeCode` 的校级管理员**完全不渲染该模块**）。
2. **接入信息与一键复制配置示例**：
   - 自动拼接当前环境 MCP 地址：`const mcpEndpoint = `${window.location.origin}/api/mcp``。
   - 提供标准 MCP 客户端 JSON 配置示例框与“复制配置”按钮：
     ```json
     {
       "mcpServers": {
         "thesis-format-check": {
           "type": "streamable-http",
           "url": "https://当前域名/api/mcp",
           "headers": {
             "Authorization": "Bearer 替换为你的API_KEY"
           }
         }
       }
     }
     ```
3. **新建密钥流程**：
   - 点击“新建 API Key” → 弹窗输入密钥名称（如“我的笔记本 Claude Code”，必填，最长 64 字）。
   - 创建成功后展示完整密钥与“复制密钥”、“复制已填入此密钥的完整 MCP 配置”快捷按钮，方便立即粘贴到客户端。
4. **密钥列表、二次查看与删除**：
   - 表格展示列：密钥名称、API Key（默认展示掩码前缀如 `tpk_8fK2m9••••••••`，支持点击“查看/隐藏”眼睛按钮随时二次查看完整明文密钥）、创建时间、最近使用时间（未使用显示“尚未使用”）、操作（“复制密钥”、“复制配置”、“删除”）。
   - 点击“删除”弹出二次确认（Modal / Popconfirm）：“删除后使用该密钥的 AI Agent 将立即无法访问系统，确定删除吗？”确认后调用 `DELETE /api/mcp-keys/{id}`。

---

## 6. 网关、反向代理与部署检查项

1. **`frontend/nginx.conf`**：
   - 现有 `location /api/` 已配置 `proxy_http_version 1.1`、`proxy_read_timeout 360s`，天然转发 `/api/mcp` 与 `/api/mcp-keys`。
   - 建议针对 `/api/mcp` 补充 `proxy_buffering off;`（或保持 JSON 直返即可正常工作，关闭缓冲可为未来扩展流式进度通知预留兼容）。
2. **`deploy/Caddyfile`**：
   - 现有 `reverse_proxy 127.0.0.1:18090` 全量透传 HTTP/1.1 与 Header（含 `Authorization`），无需改动端口或防火墙。
3. **`frontend/vite.config.ts`**：
   - 现有 `proxy: { '/api': ... }` 已覆盖本地 `http://127.0.0.1:18099` 与远程联调，开发期可直接通过 `http://localhost:5173/api/mcp` 或 `http://127.0.0.1:18099/api/mcp` 联调本地 Agent。
4. **COS 上传兼容性**：
   - 本地 Agent 通过 `curl` / Python / Node 直接向 COS 公网域名发起 `PUT` / `GET`，不触发浏览器 `Origin` CORS 预检，无需额外修改 COS CORS 规则。

---

## 7. 分阶段实施路线与验证计划

### Phase 1：数据库、API Key 核心服务与安全联动（后端基础层）
- **交付物**：
  - `V9__mcp_api_keys.sql` 迁移脚本。
  - `McpApiKey` 实体、`McpApiKeyRepository`、`McpAccessPolicy`、`McpApiKeyService`、`McpApiKeyController`（`/api/mcp-keys`）。
  - 在 `UserService` 的 `setActive(false)`、`delete()`、`resetPassword()` 中接入事务级密钥清理，并确认 `makeCollegeAdmin()` 保留已有密钥。
- **自动化验证**：
  - Testcontainers PostgreSQL 集成测试：覆盖四类角色（学生、普通教师、学院管理员、校级管理员）新建/查询/删除密钥权限、明文存储与二次读取、10 个配额上限、自主改密保留 Key、停用/删除/重置密码联动失效、教师转学院管理员保留有效性、未改初始密码拦截。

### Phase 2：Streamable HTTP MCP 协议端点与双安全链（后端协议层）
- **交付物**：
  - `SecurityConfig` 新增 `@Order(1)` `/api/mcp` 无状态 Bearer 鉴权链与 `McpApiKeyAuthFilter`。
  - `McpStreamableController` + JSON-RPC 2.0 协议模型（`initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`、`GET -> 405`）。
  - `McpToolRegistry`：实现基于当前用户角色的动态工具列表下发与跨角色调用拦截。
- **自动化验证**：
  - MockMvc / HTTP 集成测试：验证无 Key / 错 Key / 停用账号 / 待改密教师 / 校级管理员访问 `/api/mcp` 的拒绝状态码；验证学生 Key 与导师 Key 调用 `tools/list` 返回完全隔离的工具集合；验证携带浏览器 Cookie 但无 Bearer Key 访问 `/api/mcp` 被拒绝。

### Phase 3：学生端与导师端 9 个 MCP 工具适配（后端业务适配层）
- **交付物**：
  - 解耦 `SubmissionService` 预签名方法对浏览器 `TRANSFER_MODE` 的限制（或抽取内部无模式限制的预签名入口供 MCP 调用），细化不可下载文件的中文原因提示。
  - 实现学生侧工具处理器（上传申请、上传确认、我的提交列表、详情、下载 URL）。
  - 实现导师/学院管理员侧工具处理器（名下学生列表、指定学生提交列表、提交详情、下载 URL、本院启用专业列表、新增指导学生）。
- **自动化验证**：
  - 端到端业务集成测试（结合存储桩）：
    - 学生完整上传闭环（申请票据 -> 模拟未上传直接确认报错 -> 大小不符报错 -> 正常上传确认入队 -> 查列表/详情 -> 审核前请求批注稿返回清晰中文原因 -> 审核成功后获取三类下载 URL）。
    - 跨学生越权查看/下载拦截测试。
    - 导师/学院管理员数据边界测试：仅见本人名下学生、学院管理员不可见本院其他教师学生、学生转导师后原导师立即无权查看与下载、未分配学院教师新增学生拦截、学号冲突拦截且不覆盖/不转移原学生。

### Phase 4：网页端“个人信息页”密钥管理 UI 与子智能体本地 E2E 验收
- **交付物**：
  - `ProfilePage` 新增“MCP 访问密钥”模块（接入地址、一键复制配置 JSON、新建密钥、列表中支持查看/隐藏与复制明文密钥、二次确认删除），校级管理员隐藏。
  - `frontend/nginx.conf` 补充 `/api/mcp` `proxy_buffering off;` 与前端组件单测补充。
- **全链路与子智能体 E2E 验收**：
  - 执行 `mvn -B -f platform-backend/pom.xml verify`、`npm run typecheck`、`npm run test:unit`、`npm run build` 全绿。
  - 本地 `docker compose up -d --build --wait` 拉起全栈，创建教师、学院管理员与学生账号并生成 API Key，通过子智能体（Student Agent & Supervisor Agent）直接调用本地 `http://127.0.0.1:18090/api/mcp`，使用 `/Users/gqt/Desktop/测试1/课程论文_排版结果.docx` 与 `/Users/gqt/Desktop/测试1/草稿/课程论文.md` 完成真实 COS 上传、审核引擎出报告、三类文件下载、学生名册管理与跨账号权限边界验证。

---

## 8. 已确认细节汇总

1. **协议层**：采用 Spring MVC 原生无状态 Streamable HTTP 实现（按 API Key 动态返回当前角色 `tools/list`）。
2. **接入 URL**：定为 **`/api/mcp`**（复用现有代理规则）。
3. **自主改密策略**：用户自己在网页修改密码时**保留**现有 API Key；管理员停用、删除、重置密码时自动清空。
4. **未成功提交学生统计字段**：`successSubmissionCount` 返回 `0`，`lastSuccessSubmittedAt` 与 `latestProblemCount` 返回 `null`。
5. **存储与上限**：单账号最多 **10 个**有效密钥；数据库明文存储，前端列表支持**二次查看明文**；MCP 提示词统一集中维护在 `mcp-prompts.yml`。
