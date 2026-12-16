# 论文手册检验契约

## 1. 适用范围与触发

学生上传一份合订 DOCX，手册记录与论文 Submission 分离。对外材料数组固定且仅包含 `TASK_ASSIGNMENT`（任务书）、`PROPOSAL`（开题报告），每类恰好一项。其余章节只可作为解析内部边界，不生成占位结果、未检查提示或统计。首期无在线填报、阶段解锁或 Word/PDF 报告；检查成功后可按需下载含 Word 批注的 DOCX。

修改手册上传、解析、结果结构、持久化、调度、权限或页面时使用本契约。入口为 `platform-backend/.../handbook/`，前端为 `frontend/src/features/handbooks/`；不调用论文 `AuditEngine`，不改变论文三产物及统计口径。

样本只作为任务书、开题报告的结构依据，不把样本姓名、题目、日期、字体、行列号和页码硬编码为学校规则。目录条目不能替代实体材料。签名图片只能证明对象存在，不能证明本人签字、文字或真实性；视觉分页不由 XML 猜测。

## 2. API、任务与数据库签名

沿用 `ApiResponse`、`PageResponse`、CSRF、Instant/UTC 和字符串 ID。page 从 1 开始，size 默认 20、最大 100。历史按 createdAt、id 倒序。

| API | 返回与权限 |
| --- | --- |
| `POST /api/handbook-inspections` | multipart 字段 `file`；202 + `ApiResponse<HandbookInspectionView>`，仅学生，归属来自会话。 |
| `GET /api/handbook-inspections?page=1&size=20` | `ApiResponse<PageResponse<HandbookInspectionView>>`，学生本人历史。 |
| `GET /api/handbook-inspections/{id}` | `ApiResponse<HandbookInspectionView>`，学生本人或当前指导教师。 |
| `GET /api/handbook-inspections/{id}/original` | DOCX 流、UTF-8 附件名、`Cache-Control: private, no-store`，学生本人或当前指导教师。 |
| `GET /api/handbook-inspections/{id}/marked` | 按需从已保存原稿生成带批注 DOCX；UTF-8 附件名、`Cache-Control: private, no-store`，学生本人或当前指导教师。 |
| `GET /api/teacher/students/{studentId}/handbook-inspections?page=1&size=20` | 同一分页响应，当前指导教师查看指定学生历史。 |

`HandbookTasks` 是唯一 Worker 生命周期写入入口；COS IO、解析不得放入这些事务：

```java
record Claim(UUID id, String directory, int attempt, Instant startedAt,
             long fileSize, String sha256) {}
Optional<Claim> claim(Instant time);
boolean succeed(Claim claim, HandbookResult result, Instant now);
boolean fail(Claim claim, boolean retryable, String code, String message, Instant now);
int recoverExpired(Instant now);
```

迁移为 `platform-backend/src/main/resources/db/migration/V8__handbook_inspections.sql`，新增 `handbook_inspection`：

- `id uuid` 主键；`student_id bigint` 外键引用 `sys_user(id) ON DELETE RESTRICT`；原稿字段为 `original_filename`、`file_size`、`original_sha256`、`original_available`。
- 生命周期字段为 `status`、`attempts`、`upload_expires_at`、`next_attempt_at`、`started_at`、`completed_at`、`created_at`、`updated_at`；错误字段为 `error_code`、`error_message`。
- 权威结果为 `result jsonb`，版本列为 `result_schema_version`、`ruleset_version`，与 SUCCESS 同次写入。非 SUCCESS 不得持有结果/版本；SUCCESS 必须有结果、版本和完成时间；PROCESSING/SUCCESS 必须已保存原稿、有 startedAt 且 attempts > 0。
- `file_size` 为 1–52428800 字节，SHA-256 为 64 位小写十六进制，attempts 为 0–3；索引为 `idx_handbook_student_created(student_id,created_at DESC,id DESC)` 和 `idx_handbook_pending(status,next_attempt_at,started_at)`。结果发布后不可覆盖。

## 3. 请求、结果、配置与状态契约

### 结果与响应

View 固定字段：`id, studentId, originalFilename, fileSize, sha256, status, createdAt, startedAt, completedAt, errorCode, errorMessage, result, canDownloadOriginal, canDownloadMarked`。未完成时 result 为 null；canDownloadOriginal 取持久 `original_available`，FAILED 但原稿已保存时仍可下载。canDownloadMarked 仅在原稿已保存、状态为 SUCCESS 且结果存在时为 true。

`HandbookResult` 字段为 `schemaVersion, rulesetVersion, overall, problemCount, reviewCount, materials`；材料字段为 `type, name, recognition, coverage, problemCount, issues`；问题字段为 `ruleCode, ruleName, status, message, location`。版本固定 `1.0`、`handbook-2026-12-v1`，原稿哈希在 View.sha256，不另造结果内哈希来源。

技术状态为 `PENDING / PROCESSING / SUCCESS / FAILED`；`SUCCESS` 仅表示处理完成。材料识别为 `FOUND / NOT_FOUND / AMBIGUOUS`，覆盖为 `CHECKED / UNAVAILABLE`，规则状态为 `PASS / FAIL / REVIEW / NOT_APPLICABLE`：

- `FOUND` 必须配 `CHECKED`，材料 problemCount 等于其中 FAIL 数；issues 非空且同一材料 ruleCode 不重复。
- 未唯一识别的材料必须为 `UNAVAILABLE`、problemCount=null，只能包含 REVIEW；空规则名、说明或位置均无效。
- 总 problemCount 仅计 FAIL，reviewCount 仅计 REVIEW。任一材料识别不足/覆盖不可用时 overall=`INCOMPLETE`；否则有 FAIL 为 `HAS_ISSUES`，无 FAIL 为 `NO_ISSUES_IN_CHECKED_SCOPE`。
- 已识别且执行检查的材料可因图片或嵌套对象证据不足返回单项 REVIEW，它不单独触发 INCOMPLETE。未知枚举、重复/缺少材料、版本或计数异常必须拒绝，不能静默修正为成功。

### 权限、上传与存储

服务层每次读取实时账号与指导关系，并复用 `SupervisionScope`：教师可读本人当前指导学生，学院管理员仅可读本人当前指导且同院学生；校级管理员不能读取手册内容和原稿。管理权限不自动授予全院访问能力。下载准备及实际开流前均检查实时会话、账号、密码指纹、指导关系和学院范围。前端菜单、路由或隐藏按钮不能替代授权。

仅允许非空 DOCX，最多 50 MiB；后缀与实际流大小分别校验，安全读取 ZIP 部件、展开大小和 XML，禁用 DTD、外部实体，不读取远程关系。文件名去路径/控制符后长度为 1–255；COS 键固定由服务端生成 `handbooks/<uuid>/original.docx`，不接受客户端对象路径。

上传顺序为本地校验和计算哈希 → 短事务预留 → 事务外 COS 上传 → 短事务确认。预留事务先锁定学生行，重新检查账号存在、启用、无需强制改密且仍为 STUDENT，再保存 PENDING；与账号停用、删除共用学生行锁，不沿用事务外权限快照。任何状态的手册记录均是学生删除保护引用，仅有手册历史也须停用并保留历史，不能物理删除。预留 10 分钟，原稿确认前不可领取或下载。确认回执不明不得触发原稿补偿删除，后续操作以重读的持久状态为准。只有确认尚未发布、未被领取的失败上传才允许补偿删除。

下载批注后的手册只对 `original_available=true`、状态 `SUCCESS` 且结果非空的记录开放。服务从 COS 读取原稿，验证存储大小、实际字节数和 SHA-256 与记录一致，再在受控临时目录中生成，不持久化衍生文件或改变原稿、结果和检查状态。失败/排队/处理中、缺少原稿或缺少结果时返回 409 `FILE_NOT_AVAILABLE`。生成文档只包含 FAIL 的 Word 批注；优先按解析位置锚定，语义位置（如“任务书 / 论文题目”）仅在材料范围内唯一匹配到原文段落时才锚定；无法唯一匹配时使用正文末尾的零宽锚点，并在批注文字中标明“文档级批注”，不高亮无关原文。没有 FAIL 时返回原 DOCX 的副本。按钮和附件名使用“批注后的手册”；API 字段与路径沿用现有 `canDownloadMarked`、`/marked`。

批注后手册生成一次最多运行 1 个请求，不排队；满载时立即返回 503 `MARKED_GENERATION_BUSY`。原稿读取、复制和 DOCX 生成分别受各自阶段预算约束；COS 读取遵循其 5 分钟请求预算，本地复制和 DOCX 生成各最多 2 分钟，但目前没有额外的端到端请求 deadline。生成或结果超过 50 MiB 返回 503 `MARKED_DOWNLOAD_FAILED`；来源读取故障返回 `STORAGE_UNAVAILABLE`，原稿大小/哈希不符返回 `ORIGINAL_INTEGRITY_FAILED`，生成达到时限返回 `MARKED_GENERATION_TIMEOUT`。返回流关闭后清理临时目录并释放并发槽；关闭操作必须幂等。

扩展 COS 清理仅允许明确的 `handbooks/<uuid>/` 前缀，不放开根路径或任意前缀。手册独立表不参与论文提交次数、最近成功论文、论文问题数或教师论文统计。迁移采用新增表，回滚不自动删除用户原稿和结果。

### Worker 配置、预算与并发边界

以下为真实 Spring 配置键；没有独立的生产解析超时配置键，不借用论文 `platform.worker.lease`：

| 配置/预算 | 默认值与约束 |
| --- | --- |
| `platform.handbook.enabled` | true；false 仅停止手册 Worker 创建，不代表关闭 API 或取消已持久任务。 |
| `platform.handbook.lease` | `PT18M`；必须严格大于 17 分钟，否则拒绝配置绑定。 |
| `platform.handbook.poll-delay-ms` | 3000，调度 fixedDelay，先回收过期记录再领取。 |
| 原稿读取 | `CosObjectStorage.REQUEST_BUDGET=PT5M`，在 storage.get 前计时，剩余预算用于实际流复制；不信任 Content-Length。 |
| 解析 | `HandbookWorker.INSPECTION_BUDGET=PT2M`；测试构造器只允许正值且不大于 2 分钟。 |
| 生命周期事务 | `HandbookTasks` 的 TransactionTemplate timeout=60 秒；claim/succeed/fail/recoverExpired 共用。 |
| 临时目录 | 生产根为 JVM `java.io.tmpdir`，每次创建 `handbook-attempt-*`，内部为 original.docx。 |

17 分钟租约下界由 5 分钟读原稿 + 2 分钟解析 + 2 分钟批注 DOCX 生成 + 2 分钟生成文件哈希 + 5 分钟上传 + 1 分钟状态事务预算组成；默认租约为 PT18M。每个状态事务 60 秒不是“回执不明后的重读和补偿总耗时必在 60 秒内”的保证。真实大小与 SHA-256 均匹配 Claim 后才解析，流必须关闭；finally 尝试清理本次临时目录，清理失败记录安全日志，不删 COS 原稿。

Worker 必须从已校验的原稿生成批注 DOCX，并先写入 `handbooks/<uuid>/marked/attempt-<n>/marked.docx`，再通过同一 `id + attempt + startedAt` fencing 事务把 SUCCESS、检查结果和批注产物的 attempt/size/SHA-256 清单一起提交。每次重试使用独立 attempt 前缀；生成/上传失败或 fencing 拒绝时只清理该 attempt 前缀。数据库成功回执不明且无法读取状态时保留对象，避免删除已发布产物。迁移前 SUCCESS 行的清单字段允许为空，Service 对这类历史行走原稿临时生成路径；新 Worker 写入成功必须具有非空清单。

解析执行器固定 **1 个 daemon 线程 + SynchronousQueue 零队列 + AbortPolicy**。超时/中断会 cancel(true)，但这不保证解析器已经退出。不响应中断的解析器仍占住唯一线程，后续提交产生 `INSPECTION_BUSY`；不能增建线程或排队掩盖占用，恢复依赖该解析器退出或重启服务。close 只 shutdownNow，不无限等待。处理入口已中断时不创建临时目录、不读取原稿，并保留中断标志。

### 租约令牌、重试与回执不明

claim 每轮最多查 10 个候选，逐条短事务行锁；回收每轮最多查 20 个候选。领取的 startedAt 截断到微秒，与 PostgreSQL 精度一致。完成/失败必须同时匹配 **id + attempt + startedAt**，且状态仍为 PROCESSING、`startedAt <= now < startedAt + lease`；返回 false 即被 fencing 拒绝，不转写成失败。

可重试失败在 attempts < 3 时转 PENDING，nextAttemptAt=now+30秒；第 3 次或不可重试失败转 FAILED。第 1/2 次 PROCESSING 超租约由 claim 重新领取；第 3 次由 recoverExpired 终结。回收使用 `startedAt < now - lease`，恰好到期时旧令牌已不能提交，下一次越过边界的轮询才可回收。未确认上传到期转 UPLOAD_EXPIRED。终态后只能重新上传，不设手动重试接口。

succeed 抛异常不能证明回滚：先重读数据库，已 SUCCESS、新 attempt 或不同 startedAt 均不覆盖；仅相同令牌仍 PROCESSING 才经 tasks.fail 再次校验租约。重读失败留待租约恢复。fail 回执不明也先重读并记录，不盲目重放写入。Worker 所有失败均保留 COS 原稿；日志只记录检查 ID、attempt、稳定 code/异常类型，不输出正文、签名 URL 或异常全文。

### 前端消费

学生入口 `/student/handbooks`，详情 `/handbooks/:id`，教师从现有学生详情进入。独立 Query 键和 URL 分页，queryFn 传 AbortSignal；只在排队、处理中轮询。离页或身份切换后的迟到上传响应不能导航或写入旧身份缓存；401/403/404 隐藏已缓存内容。

只展示两项材料；`SUCCESS` 显示处理完成，总结论单独显示。异常 DTO 应显示结果不可用，不保留部分结果冒充完整。原稿和批注后手册下载分别跟随 `canDownloadOriginal`、`canDownloadMarked`，下载错误保留可恢复反馈。不得出现其他七项材料、报告按钮或“本版本未检查”产品提示。

## 4. 校验与错误矩阵

| 条件 | 对外/持久行为 |
| --- | --- |
| 未登录、会话失效；其他学生、前任导师、校级管理员，或学院管理员访问非本人指导/跨院学生 | 按平台认证返回 401/403，不读取原稿；不存在的可访问记录为 404 HANDBOOK_NOT_FOUND。 |
| 空文件、错误后缀、非法文件名、非法分页 | 400 EMPTY_FILE / INVALID_FILE_TYPE / INVALID_FILENAME / INVALID_PAGE；非法上传不预留任务。 |
| 声明大小或实际流超过 50 MiB | 413 FILE_TOO_LARGE，不以声明大小绕过上限。 |
| 上传校验发现损坏/危险 DOCX | 400 INVALID_DOCX；取消校验为 503 VALIDATION_TIMEOUT，本地保存 IO 失败为 503 UPLOAD_UNAVAILABLE。 |
| COS 上传失败 | 503 STORAGE_UNAVAILABLE；先尝试持久化失败，只有补偿状态确认后才删除精确前缀。 |
| 原稿未确认就下载；上传确认已过期 | 409 FILE_NOT_AVAILABLE / UPLOAD_EXPIRED；已确认的过期原稿仍保留。 |
| 批注后的手册尚无 SUCCESS 结果、原稿不可用或结果缺失 | 409 FILE_NOT_AVAILABLE；不得生成或下载。 |
| 批注后手册下载时 COS 读取失败、原稿大小或哈希不符 | 503 STORAGE_UNAVAILABLE / ORIGINAL_INTEGRITY_FAILED；不改检查状态或原稿。 |
| 批注后手册生成超时、并发槽已满、DOCX 生成失败或超过 50 MiB | 503 MARKED_GENERATION_TIMEOUT / MARKED_GENERATION_BUSY / MARKED_DOWNLOAD_FAILED；清理临时文件并允许稍后重试。 |
| Worker 实际原稿大小或哈希不符、超限 | ORIGINAL_INTEGRITY_FAILED，不重试，不调用解析器。 |
| Worker 无效 DOCX | INVALID_DOCX，不重试，原稿保留。 |
| 解析超时/中断；唯一线程仍被占用 | INSPECTION_TIMEOUT / INSPECTION_BUSY，可重试，仍受最多 3 次限制。 |
| 读取原稿 IO 故障；解析或结果契约异常 | STORAGE_UNAVAILABLE / INSPECTION_FAILED，可重试，不发布空结果成功。 |
| 完成回执不明且重读为相同令牌仍 PROCESSING | INSPECTION_COMMIT_FAILED，可重试，但 fail 仍须通过 token/租约校验。 |
| 旧令牌、已过期或其他终态 | succeed/fail=false，不改新状态，不删除原稿；数据库不可读时等待恢复。 |
| 处理成功但材料缺失/重复 | 技术 SUCCESS + 结果 INCOMPLETE；不可用材料问题数为 null，不算零问题通过。 |

传入 tasks.fail 的公开 code 必须匹配 `[A-Z_]{1,64}`，message 非空且不超过 500 字符；内部异常不得直接成为公开文案。

## 5. 正常、基准与异常案例

- 正常：合订 DOCX 唯一识别两项目标并完成检查，发布一份不可变结果；本人/当前导师可读，其他材料不出现。
- 基准：两项均 FOUND + CHECKED、无 FAIL 但有一个签名真实性 REVIEW，overall 为 NO_ISSUES_IN_CHECKED_SCOPE，reviewCount=1；不宣称整本手册合格。
- 异常材料：任务书只在目录中出现，实际未识别；任务书为 NOT_FOUND + UNAVAILABLE、problemCount=null，总体 INCOMPLETE，即使总 FAIL 数为 0。
- 异常执行：attempt 1 完成回执丢失，重读已 SUCCESS 时不再失败；重读已 attempt 2 时不能写旧结果；解析器超时但未退出时下一次受控 BUSY，不新增解析线程。

## 6. 必需测试与断言

测试位于 `platform-backend/src/test/java/cn/luwneshacha/platform/handbook/`，每次涉及的契约至少覆盖：

- `HandbookResultTest`、`HandbookTasksTest`：恰好两种材料、版本/重复规则/汇总拒绝，REVIEW 与 INCOMPLETE 分离，批注清单 attempt/大小/SHA-256 校验，四类生命周期事务 timeout 均为 60 秒。
- `HandbookInspectionTest`：原稿确认前不可领取；30 秒重试、最多 3 次、租约边界、终态结果不可覆盖、失败原稿仍可下载。
- `HandbookWorkerTest`：实际大小和哈希、忽略错误 Content-Length、无效 DOCX 不重试；验证批注 DOCX 上传先于 SUCCESS，artifact 清单绑定当前 attempt；预中断不读 COS 且标志保留；忽略中断的解析器先超时后 BUSY、无第二解析线程；提交回执不明时重读清单并保留已发布/未知产物、fencing 拒绝清理精确 attempt 前缀，原稿保留、临时文件清理。
- `HandbookInspectorTest`：真实结构、标题变体、目录排除、缺失/重复、表内结构及不确定证据，不把样本个人信息固化为规则。
- `HandbookServiceTest`：安全上传、预留锁内账号删除/停用/强制改密/角色变化拒绝且不写历史或 COS、实际流上限、精确补偿前缀、未知提交回执不删原稿、本人/当前导师授权、排队下载前撤权、批注后手册可用状态/原稿完整性/失败恢复/流关闭清理与幂等性，以及分页边界。
- `HandbookPersistenceIntegrationTest`：真实 PostgreSQL/Flyway V8、JSONB 往返、数据库约束、微秒令牌与过期 attempt 拒绝、关系变更后的历史/详情/下载授权；替身不能代替行锁/数据库验收。
- `frontend/src/features/handbooks/{HandbookPages,HandbookFlows}.test.tsx`、`handbook-state.test.ts`：上传/轮询/完成/失败后重传、仅两项、异常 DTO、401/403/404 隐藏缓存、身份切换迟到响应不能导航或污染缓存。
- 配置边界必须断言默认 PT18M 合法、null/不大于 PT17M 拒绝；发布需另验真实样本、数据库、COS 和浏览器关键路径。API 替身浏览器验证只证明前端行为，不代表真实 PostgreSQL/COS 已验收。测试执行结果归任务验证记录，不由本规范宣称通过。

## 7. 反例与正确做法

错误：只凭 attempt 相等或把传给成功提交的时间固定为开始时间，就允许旧 Worker 覆盖结果。

```java
// 正确：短事务行锁后，使用当前时间校验完整令牌和租约。
if (!item.owns(claim.attempt(), claim.startedAt(), now, lease)) return false;
item.succeed(result, now);
```

错误：Future 超时即认为线程停止，创建新执行器或无界队列继续接文档。正确：固定单线程、零队列，cancel(true) 后仍以 BUSY 暴露未释放的占用，保留有界重试和恢复边界。

错误：catch 完成事务异常后直接写 FAILED 或删除 COS 原稿。正确：先重读持久状态，仅相同仍处理中的令牌进入受 fencing 保护的失败路径；回执未知保留文件，等待租约恢复。
