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

`HandbookResult` 字段为 `schemaVersion, rulesetVersion, overall, problemCount, reviewCount, materials`；材料字段为 `type, name, recognition, coverage, problemCount, issues`；问题字段为 `ruleCode, ruleName, status, message, location`。schema 版本固定 `1.0`；当前新写入规则集为 `handbook-2026-12-v5`，读取详情和历史结果必须兼容 `handbook-2026-12-v1`、`handbook-2026-12-v2`、`handbook-2026-12-v3`、`handbook-2026-12-v4` 和当前版本。Worker 发布只接受 v5，未知版本和旧版本的新发布必须拒绝；原稿哈希在 View.sha256，不另造结果内哈希来源。

手册正文检查沿用论文正文格式契约：中文及中文标点为宋体（允许 SimSun/NSimSun 等等价名称），外文和数字为 Times New Roman，小四号为 24 半点，首行缩进为 200/100 字符单位或 480 twips，行距为 360 / auto。格式证据从段落直接属性、段落样式继承链、字符样式继承链和文档默认值按 OOXML 覆盖顺序解析；主题字体或缺失属性无法确定时返回 REVIEW。正文范围只包括任务书四个小节、开题报告三个小节和指导教师意见的实际内容段落，字段标签、题目、签名、目录和后续阶段材料不进入格式检查。方括号数字引用标记按论文共享 `CitationFormatChecker` 单独检查 Times New Roman、小四号和上标状态，并从普通 `BODY-FONT/BODY-SIZE` 候选中排除，避免把引用标注误报成普通正文 run 字体问题；不把论文专属引用顺序、文末对应关系和句末位置规则移植到手册。引用 FAIL 使用论文原 `CommentWriter` 的批注文案。每个不同的共享格式规则 FAIL 生成独立 `Issue`，使用“材料 + 段落序号 + 共享 ruleId”的唯一规则码和 Reader 原段落 location；同一规则在同段多个 run 重复触发时去重。批注器按每个 FAIL issue 在同一原段落分别写一个 Word 批注。`problemCount` 按独立 FAIL 规则数计数。REVIEW 仍按段落聚合，不转换成 FAIL。

格式证据适配器的入口为 `HandbookDocxFormatting.Sheet.parse(Document styles, Document theme, Document settings)`；保留单参数入口用于没有主题证据的文档。Reader 仅按 document 关系加载唯一、安全、包内且 ContentType 正确的主题和设置部件，不按固定文件名猜测，不跟随外部关系。主题字体同级优先于同槽显式字体，直接 run 格式覆盖继承样式；`a:ea`/`a:cs` 为空时，只能按 `w:themeFontLang` 的明确语言/脚本选择补充字体，例如 zh-CN→Hans、zh-TW→Hant。缺失或冲突证据保持未知，不能默认中文或用期望字体补值。完整段落继承链没有 `w:line` 时按论文解析器取默认单倍 240，缺省 `lineRule` 按共享规则的 auto 语义；段前间距与 docGrid 不能替代行距。缺失/循环样式链仍未知，显式非法行距保留 invalid 证据交由共享规则判断。

签名规则只检查字段是否填写，不验证笔迹真实性。Reader 的 `Line.embeddedImage` 仅在图片引用关系唯一、为内部 image 关系、安全目标存在且非空、ContentType 为 image/* 时成立；裸 drawing、外部图片、缺失或空部件不能作为填写证据。Inspector 限定唯一签名标签的同段、同格后续段落或紧邻右格，止于下一标签、日期及格/行边界，不借用另一位签名、第二导师或后续材料的图片。明确文字/图片为 PASS，缺字段/空白/纯日期为 FAIL，重复标签、无法归属或解析的对象为 REVIEW。PASS 文案只说明填写证据，不宣称本人签名；不得为清除 REVIEW 修改未知状态或过滤结果。

实现必须直接调用 `format-rules` 中论文正文使用的 `ParagraphFormatChecker`、`CitationFormatChecker` 和 `RuleSet.schoolV1()`；正文格式批注文案使用 `BodyFormatComments`，引用编号批注文案使用 `CitationFormatComments`（其来源为论文 `CommentWriter` 的既有文案）。手册模块只负责识别材料正文范围，并将 DOCX 段落/run 证据映射到共享格式模型；不得另写格式判定或批注文案。发现论文共享规则本身存在漏检时，应在共享规则层修正并让论文与手册共同使用，不得只给手册增加一套旁路规则。

标题段落直接复用 `HeadingRules.check(HeadingFormatting, RuleSet)` 与 `HeadingRuleComments.suggestion(CheckResult)`，不再同时执行相冲突的正文格式规则。一级章号与标题之间为两个普通空格，二、三级为一个普通空格；编号内部空白、Tab、全角/NBSP/零宽分隔符及跨 run 证据按同一共享规则处理，不预先规范化为普通空格。`第 1章`、`第1 章` 与中文章号内部空白均为 `HEAD-01-SPACING` FAIL，保留既有 `HEADING_NUMBER_SPACING_MISMATCH` 原因码；批注应展示真正修正值（如“第1章”），不得把“章节序号内部不夹空格”这一规范说明当作替换文本。手册提取正文时，已识别的编号/样式标题即使以栏目名称开头且同段有正文（如 `3.1预期结果：系统应实现稳定运行`），也必须保留完整段落进入共享标题检查，不能裁掉编号后误当正文。普通栏目标签继续按既有材料边界处理；NFKC 只用于栏目定位，不能使未被共享规则识别的全角编号栏目冒充标题或污染答案字体检查，明确 Heading 样式仍按共享证据检查。各标题格式规则 FAIL 仍分别生成独立 Issue 和批注，不按段落合并。测试须穿过真实 DOCX Reader/Inspector，并覆盖正确普通空格、特殊空白、跨 run、同段栏目后缀和普通标签负例。

参考文献检查复用 `format-rules` 的 `ReferenceEntryParser`、`ReferenceRules` 和 `ReferenceRuleComments`。手册适配器只识别开题报告中参考文献小节的范围、传递文本/编号/段落与 run 格式证据，并把共享 `SourceAddress` 映射到原始 `Line.location`；不得复制编号、类别、著录字段、集合规则或批注文案。REF-02、重复编号 REF-03、REF-05 和参考文献格式规则适用于纯文献表；依赖论文正文引用关系的规则不适用于手册。存在未解析非空候选时，不能按已解析条目数错误执行 REF-05，应 REVIEW；确认范围内零条时按 REF-05 执行零条判定，范围不唯一或证据不完整时 REVIEW。已确认的 Word 自动编号要传递共享 parser；无法解析的复杂编号返回 REVIEW。

`ReferenceEntryModel.automaticNumbering` 表示该条目的编号来自 Word 生成的标签，不能仅凭段落有 `numPr` 就置 true。原文有手写 `[n]` 时，即使段落还带项目符号，也须保留手写编号及其空格检查。共享 REF-07 继续检查生成编号的连续性，但不诊断自动编号分隔符或为缺少分隔符证据生成 REVIEW；自动编号禁用策略由调用方的全文编号规则执行。回归须同时覆盖 `AutomaticNumberingPolicyTest`、`ReferenceRuleCheckerTest` 与共享 `ReferenceRulesTest`，避免共享规则迁移引入相反策略。

括号与标点按字符字体槽判定：全角中文括号/标点走 East Asia，ASCII 半角括号/标点走 ascii；即使 `(`、`)` 独立位于 run 且没有字母或数字，也必须检查 ascii 字体。逐个判断实际使用的字体槽：任一已知槽不符即为 FAIL，不能被同一 run 的其他未知槽遮蔽；没有已知错误但缺少所需槽证据时才为 REVIEW，全部所需槽已知且正确时为 PASS。hAnsi 等未知槽不得作为已知不匹配，未使用槽缺失不影响判定；不得因 run 只含标点而 PASS，也不得要求所有括号统一形态。共享 `ParagraphFormatChecker.checkFont` 的候选范围同时适用于论文与手册正文。

Word 批注调用 `ReferenceRuleComments.wordComment(CheckResult)`，报告建议调用 `reportSuggestion(CheckResult)`，不能用报告断言覆盖历史 Word 文案。前者以论文原 `CommentWriter` 为来源，后者以原 `RuleDescriptions` 为来源；重复编号、引用范围不匹配、页码连接号空格使用论文报告中已有的精确建议，避免把不适用的正文引用顺序或缺字段说明套到手册问题。不得把这几个适配分支宣称为原 Word 文案逐字保留。

参考文献 FAIL 必须按共享规则码与真实源段落分组；同一段落同一规则的重复发现可去重，不同段落即使规则相同也必须生成不同 issue，并使用唯一规则码和该段单一 `Line.location`。集合规则使用其共享 finding 的真实源位置。禁止把多条 `location` 用“；”拼成一个 issue：`HandbookMarkedDocument.resolveAnchor` 的精确接口只接受单位置，串联会丢失锚点而退为文末批注。例如两条文献都违反 REF-FONT，应有两条 FAIL 和两条分别锚定各自文献段落的批注；source 无法唯一映射时须 REVIEW，不能用虚假段落位置生成 FAIL。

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
- 基准：两项均 FOUND + CHECKED、无 FAIL 且字段有明确填写证据时可无 REVIEW；复杂对象无法归属时保留 REVIEW，overall 为 NO_ISSUES_IN_CHECKED_SCOPE；不宣称整本手册合格或签名真实。
- 异常材料：任务书只在目录中出现，实际未识别；任务书为 NOT_FOUND + UNAVAILABLE、problemCount=null，总体 INCOMPLETE，即使总 FAIL 数为 0。
- 异常执行：attempt 1 完成回执丢失，重读已 SUCCESS 时不再失败；重读已 attempt 2 时不能写旧结果；解析器超时但未退出时下一次受控 BUSY，不新增解析线程。

## 6. 必需测试与断言

测试位于 `platform-backend/src/test/java/cn/luwneshacha/platform/handbook/`，每次涉及的契约至少覆盖：

- `HandbookResultTest`、`HandbookTasksTest`：恰好两种材料、版本/重复规则/汇总拒绝，REVIEW 与 INCOMPLETE 分离，批注清单 attempt/大小/SHA-256 校验，四类生命周期事务 timeout 均为 60 秒。
- `HandbookInspectionTest`：原稿确认前不可领取；30 秒重试、最多 3 次、租约边界、终态结果不可覆盖、失败原稿仍可下载。
- `HandbookWorkerTest`：实际大小和哈希、忽略错误 Content-Length、无效 DOCX 不重试；验证批注 DOCX 上传先于 SUCCESS，artifact 清单绑定当前 attempt；预中断不读 COS 且标志保留；忽略中断的解析器先超时后 BUSY、无第二解析线程；提交回执不明时重读清单并保留已发布/未知产物、fencing 拒绝清理精确 attempt 前缀，原稿保留、临时文件清理。
- `HandbookInspectorTest`：真实结构、标题变体、目录排除、缺失/重复、表内结构及不确定证据，不把样本个人信息固化为规则；参考文献不进入正文缩进检查，未解析条目数量为 REVIEW，明确空表为数量 FAIL；同一 REF 规则在不同段落失败时保留独立单段位置和唯一规则码。
- `HandbookSpacingEvidenceTest`、`HandbookThemeFontsTest`、`HandbookRelatedPartsTest`、`HandbookSignatureEvidenceTest`：完整链默认单倍、未知/循环链及非法值；真实主题语言与覆盖顺序；内部部件路径/关系/类型/大小边界；签名填写范围、日期/占位、跨签名图片不得借用及不可解析证据。错误示例：见到 theme 直接未知、见到签名标签一律 REVIEW；正确示例：读取真实主题并解析字体、按字段局部证据判定填写状态。
- `ParagraphFormatCheckerTest`、`CitationFormatCheckerTest`、`ReferenceRulesTest`：独立全角/ASCII 括号 run 的正确字体通过、错误字体 FAIL、缺少字体证据 REVIEW；引用覆盖错误/正确字体、上标、未知证据、跨 run 匹配及从正文候选剔除；共享 Word 批注文案与报告建议按各自来源断言。`HandbookInspectorTest` 须穿过真实 Reader/Inspector 证明上标引用只生成共享 CITE-01 规则批注。`HandbookMarkedDocumentTest`：至少两条文献同一规则失败时，新增批注数等于 FAIL，且每个批注 ID 的 start/end/reference 都位于对应真实文献段落，不能只验证 comment 总数或落在文末的批注。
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
