# 学院账号与专业目录契约

## 1. Scope / Trigger

- 修改账号列表、创建、编辑、启停、删除、Excel 导入、导师候选或专业目录时适用。毕业生按导师名单管理，不引入班级；学生年级为可筛选的显式四位年份，不从学号推断。
- 学校固定“山东石油化工学院”；学院由后端College枚举和用户/专业目录两处Flyway检查约束共同限定，V7在原有三院基础上扩展到10个学院。公开登录目录和校管目录复用同一来源，院管目录仍仅本院。已有EDUCATION_ARTS归属按用户确认保留，不因新增文学院改名或迁移。
- sys_user.college_code 是归属权威字段。旧值 null 表示待归属，不根据专业、导师或前端选项推断；ADMIN 且学院为空是校级管理员，非空是学院管理员。
- 已有教师兼任学院管理员时，复用同一账号并显式转换；普通创建、资料编辑和重复工号错误不得隐式改变角色，也不能删除原教师后重建管理员。

## 2. Signatures

| 接口 | 参数/响应 data |
| --- | --- |
| GET /api/admin/catalog | {schoolName,colleges:[{code,name}]}；校管返回全校10院，院管仅本院 |
| GET /api/admin/majors?collegeCode= | [{id:string,collegeCode,name,active}]，包含停用项 |
| POST /api/admin/majors | {collegeCode,name} → 201 MajorView |
| PATCH /api/admin/majors/{id} | {name} → MajorView；同步更新本院使用旧名称的师生账号专业 |
| PATCH /api/admin/majors/{id}/active | {active:boolean} → MajorView |
| GET /api/admin/users | role 必传；q="",active?,collegeCode?,grade?,page=1,size=20 → PageResponse<UserView>；学生 grade=UNSET 可筛旧空值 |
| GET /api/admin/teachers | collegeCode 必传，q="",page=1,size=20 → PageResponse<UserView>，不截断第101名之后的候选 |
| POST /api/admin/users | {username,name,role,major?,teacherId?,collegeCode,grade?} → 200 UserView；新学生 grade 必填 |
| PATCH /api/admin/users/{id} | {name,major?,teacherId?,collegeCode,grade?} → UserView |
| POST /api/admin/users/{id}/active | {active:boolean} → {user,assignedStudents,message} |
| POST /api/admin/users/{id}/reset-password | → UserView，恢复初始密码；教师/管理员须改密，学生无需强制改密 |
| POST /api/admin/users/{id}/college-admin | {expectedCollegeCode:string} → 200 UserView；仅校管显式将已有教师设为学院管理员 |
| DELETE /api/admin/users/{id} | → {outcome:'DELETED'或'DEACTIVATED',user:UserView或null,message} |
| 管理员 Excel preview/execute | multipart 的 collegeCode 可选范围约束；校管可逐行导入多院，院管仅本院；学生模板为学号、姓名、学校、学院、专业、年级、指导教师工号，教师模板为工号、姓名、学校、学院、专业 |
| GET /api/teacher/majors | 当前教师本院启用专业；无学院返回409 COLLEGE_UNASSIGNED |

- UserView 包含 collegeCode、collegeName、grade；未知学院两项为空，旧学生未知年级为 null。
- V3 增加可空 sys_user.college_code varchar(32) 和索引 (college_code,role,is_active)；新增 major_catalog(id bigint identity,college_code varchar(32),name varchar(64),is_active boolean)，同院专业名唯一。迁移不自动补旧账号学院，不改提交记录。

## 3. Contracts

- 沿用会话、CSRF、教师/管理员首次改密限制、{data,error,requestId}、字符串ID、UTC时间和1起始分页（每页1–100）。学生新建、导入、重置及存量迁移后 `mustChangePassword=false`；学生自愿修改密码仍可用。未知JSON字段拒绝，不能忽略伪造权限字段。
- 每请求从数据库读取当前账号；写操作锁定操作者行，再校验角色、启用状态、改密状态和学院。会话中的旧学院不能授权。
- 校管管理全校师生与学院管理员，不能操作校级管理员目标；院管只能管理本院师生和专业，不能列出或管理任何管理员。学院查询和目标ID均在服务端约束。
- 新账号必须有合法学院；校管创建的ADMIN只能是学院管理员。院管创建师生可继承自身学院，不能指定其他学院。
- 角色转换由 `UserService.makeCollegeAdmin(current,id,MakeCollegeAdmin)` 承载，`expectedCollegeCode` 是打开确认框时展示的合法学院快照，必填。事务按专业共享协调锁、操作者行锁、目标行锁的顺序读取当前数据库权限与目标状态；仅启用且已分配合法学院的 TEACHER 可转换，学院须与快照相同。一般资料 PATCH 仍不可修改角色。
- 转换仅将同一账号的 `role` 改为 ADMIN，并按现有管理员约束清空 `major`；ID、工号、姓名、学院、密码哈希、启停及强制改密状态、学生 `teacher_id` 关系均保留，无新增迁移、不生成新密码。会话下一请求按数据库新角色授权，学院管理员继续使用本人指导学生能力，不能继续访问仅教师统计。
- 管理员新建撞已有教师时，前端提供“查看已有教师”，按原工号切至教师列表并清除启停、学院、年级及分页旧筛选。校管核对姓名、工号、学院及权限变化后才能打开独立转换确认；取消不写入，pending 禁止关闭和重复确认。成功定位同一管理员账号并失效 `users`、`teacher-options`、`dashboard` Query，提示原密码和指导关系已保留，不能显示新账号初始密码。
- 转换暂时失败保留确认上下文供重试；目标学院、角色、启停或存在状态已变时，须刷新列表后重新核对并确认。刷新中、刷新失败及旧缓存列表不得开启新转换；学院管理员不展示转换入口，授权仍由后端校验。
- username为3–32位字母、数字、下划线；姓名非空且最多64字符；专业可空且最多64字符；teacherId可空，提供时为正整数字符串。学生须填写 2000–2100 的年级（旧账号可为 null）且可有导师；教师可有专业但无导师/年级；管理员无专业/导师/年级。
- 专业名trim、非空、最多64字符；同院同名包含停用项，不因停用释放名称。新建或更改师生专业须在本院启用目录中。未改动的历史专业可保留；从已有非空学院转院必须重新校验。旧账号从未知学院补录时不猜测或抹去历史专业。
- 专业改名只接受name，保留id、学院、启停状态；与启停共用专业行悲观锁，防止并发整行更新相互覆盖。账号专业为文本字段，改名同事务内以单条JPQL同步本院、旧名称精确匹配、STUDENT/TEACHER账号的major及updatedAt（含停用账号），其他字段/学院/专业/管理员不变；同名无操作，失败全部回滚。批量更新后清理持久化上下文，不能逐账号载入保存而覆盖并发资料。
- 专业赋值与改名协调由MajorAssignmentLock负责：PostgreSQL事务级固定advisory键MAJORSNC；create/createStudent/update在任何用户行锁前获取共享模式，rename在操作者行锁前获取独占模式。仅该适配器用固定参数原生SQL，业务数据仍JPA；事务结束释放，无session锁或REQUIRES_NEW。不得将协调锁放在validateActive中形成反向等待，或仅依赖bulk update而放任并发写入旧名。数据库锁等待/故障沿用真实错误，不伪造成功。
- 前端专业修改弹窗明确同学院既有师生资料同步；成功刷新majors、teacher-majors、users、teacher-options、students、student和teacher-insights查询，失败保留输入和旧资料。
- 管理员学生Excel导入在预检及执行时均要求专业、指导教师工号必填；空单元格和全空白（含全角及不换行空格）视为缺失。两项同时缺失时合并提示，failedCount仍按失败行计数；该校验在数据库已有账号跳过之前执行。不扩大到教师账号导入、手动账号表单或当前导师自导名单。
- 学生导师须是同院、启用的教师或学院管理员（ADMIN且collegeCode非空），校级管理员不能担任导师。`/api/admin/teachers` 的导师候选包含这两类账号；账号管理的 `role=TEACHER` 分类仍仅列教师，不改变账号角色。创建、编辑及Excel导入共用导师校验，创建或更新学生时锁导师行。
- 学院管理员“我的学生”资格只用于本人指导且同院的学生；管理全院账号不等于可读取全院论文。名单、学生详情、历史、论文详情及下载（含异步打开流前的重新核验）均按数据库当前角色、学院和teacherId授权。校级管理员没有这项能力，教师统计仍仅限教师角色。
- 教师或学院管理员已有学生且原学院非空时，变更学院返回冲突；补录旧教师学院不自动修改其学生。院管停用提示同样返回名下学生数量。
- 删除按**受保护入向引用**判断：被学生引用的教师或学院管理员、有任意论文提交或任意状态手册记录的学生原子停用，保留关联与历史，返回DEACTIVATED及账号；无此类引用时永久删除，返回DELETED、user=null。学生仅有teacherId、没有论文及手册历史时允许删除，保留教师。
- 删除与新增关联共享被引用账号行锁：创建学生锁导师；论文代理上传、直传预留及手册预留在短事务内再次锁定、核验学生后创建记录。停用/删除先提交时，迟到创建不得沿用事务外旧权限；创建先提交时，删除查到关联后停用。COS传输与签名不持有数据库行锁。数据库外键保留ON DELETE RESTRICT，不做级联删除。
- 教师名单导入和统计的逐行事务、十项口径见[教师名单契约](teacher-roster-contract.md)；教师新增学生从数据库当前教师继承学院及teacherId。

## 4. Validation & Error Matrix

| 条件 | HTTP / error.code |
| --- | --- |
| 未登录 | 401 UNAUTHENTICATED；HTTP会话守卫处理失效会话 |
| 教师/管理员首次未改密、停用或已删除账号 | 会话守卫401/403；服务写事务重读时拒绝，无新记录。学生无需首次改密 |
| 学院必填未提供 / 非法代码 | 400 COLLEGE_REQUIRED / 400 INVALID_COLLEGE；必传查询参数缺失为400 INVALID_REQUEST |
| 跨院目标、院管操作管理员、校级管理员目标 | 403 COLLEGE_SCOPE_FORBIDDEN |
| 教师学院未分配 | 409 COLLEGE_UNASSIGNED |
| 用户不存在 / 用户名重复 | 404 USER_NOT_FOUND / 409 USERNAME_EXISTS |
| 新建 ADMIN 的工号已属于 TEACHER | 409 TEACHER_ACCOUNT_EXISTS；只提供显式转换入口，账号不变；其他撞号仍为 USERNAME_EXISTS |
| 转换目标已非 TEACHER（包括并发重复转换） | 409 TEACHER_REQUIRED，不再次写入；校级管理员目标仍按既有作用域规则返回403 |
| 转换目标停用 / 没有学院 | 409 ACCOUNT_INACTIVE / 409 COLLEGE_UNASSIGNED；不自动启用或补学院 |
| 转换目标当前学院与确认快照不同 | 409 ACCOUNT_CHANGED；前端刷新并重新确认 |
| 转换请求缺少或空白 expectedCollegeCode / 学院代码非法 | 400 VALIDATION_ERROR / 400 INVALID_COLLEGE，不填默认学院 |
| 校验注解不通过 / 搜索超过100字符 / 非法分页 | 400 VALIDATION_ERROR / 400 INVALID_QUERY / 400 INVALID_PAGE |
| 管理员带专业/导师/年级，或教师带导师/年级 | 400 INVALID_PROFILE |
| 导师不存在、停用、跨院、不是教师或学院管理员、超long范围 | 400 INVALID_TEACHER；字符串格式不满足正整数为400 VALIDATION_ERROR |
| 非本院启用专业 / 专业不存在 / 同院重名 | 400 INVALID_MAJOR / 404 MAJOR_NOT_FOUND / 409 MAJOR_EXISTS |
| 有学生的教师转离原非空学院 | 409 TEACHER_HAS_STUDENTS |
| 外键、唯一约束等数据库完整性冲突 | 409 DATA_CONFLICT，不伪造删除或创建成功 |

## 5. Good / Base / Bad Cases

- Good：校管录入本院专业和导师；院管只能选择本院启用导师，伪造跨院ID被拒绝。有关联教师删除返回停用，学生和论文均保留。
- Base：旧账号无学院，只向校管呈现待归属；空专业目录不造选项。学生关联导师但没有论文及手册历史可删除，导师仍存在。
- Bad：从专业名称猜学院、只在前端过滤导师、把teacherId视为学生的删除保护入向引用，或在学生停用后仍用初步校验结果新建提交。
- 角色转换：Good 为校管核对后将同一启用教师设为学院管理员，原密码、强制改密状态及指导关系不变；Base 为新工号走普通创建、取消转换不写入；Bad 为确认后目标转院、停用或已转换时继续使用旧快照写入。

## 6. Tests Required

- AccountSecurityIntegrationTest：校管/院管列表、候选、创建、编辑、停用、删除和导入隔离；跨院ID拒绝；旧会话学院改变与停用立即生效；专业启停、重名和旧专业保留。新建及重置后的学生可直接访问 `GET /api/submissions`，教师/管理员仍须改密。
- Flyway V4 升级测试：只清除既有学生强制改密标志，保持所有账号的密码哈希及教师/管理员标志原值。
- 删除断言：无关联教师永久删除；有关联教师、有论文提交或仅有手册记录的学生停用；仅有导师且无论文及手册历史的学生永久删除且导师保留；校级管理员拒绝删除。
- SubmissionIntegrationTest：真实PostgreSQL行锁下，代理上传和直传在并发学生停用提交前等待，提交后返回拒绝且无论文记录/存储对象；校验期间学生被删除也不能创建记录。
- TeacherStudentIntegrationTest、TeacherStatisticsIntegrationTest：学院继承、专业目录、名单只归属于当前教师及统计口径；ReportAvailabilityMigrationTest：V1→latest保留旧账号和提交，学院保持null。
- AdminScopeTest：校级与学院级作用域。执行Maven compile/testCompile与全量测试；数据库环境不可用时明确区分已通过单测和未执行的PostgreSQL断言，不以H2或mock冒充。
- MajorRenameHttpTest：真实MVC/安全/服务边界验证请求、权限、重复名、输入错误及状态保留；专业同步服务/真实PostgreSQL用例验证本院师生同步、他院及无关字段不变、失败回滚、并发创建/编辑与改名的双向顺序以及启停/改密不丢失更新。隔离仓储的服务测试不能替代真实数据库锁验证。
- AdminStudentImportRequiredFieldsTest：真实Excel读取与导入服务验证预检/执行的单项或双项缺失、多种空白、混合有效行、失败行计数、已有账号先验及教师导入/本人名单不回归。
- TeacherAdminConversionServiceTest、TeacherAdminConversionHttpTest：真实服务/MVC边界覆盖新建撞教师只报冲突、专用接口权限/CSRF/参数/错误码、同ID和凭据/关系保留、旧会话下一请求生效及新工号普通创建。AccountSecurityIntegrationTest 的真实PostgreSQL用例验证持久化、强制改密保留、目标学院/启停变化和不同校管并发转换；仓储隔离测试不能替代事务与锁证据。
- `frontend/e2e/admin-role-promotion.spec.ts`：375/1440px 覆盖撞号定位、取消、确认、pending 禁止关闭与重复提交、暂时失败重试、学院变化、慢刷新及失败恢复、权限、新工号普通创建；确认框须说明清空教师专业和原教师统计不再可用。受控HTTP浏览器验证与真实PG/生产账号验收分别记录。

## 7. Wrong vs Correct

- Wrong：DELETE直接级联删除论文，或学生只因有导师就一律停用。
- Correct：事务内锁目标，再检查指向目标的受保护引用；有关联返回真实DEACTIVATED，无论文及手册历史学生可删并保留导师。
- Wrong：上传先读取启用状态，在后续事务直接写入论文。
- Correct：预留提交的短事务再次findByIdForUpdate并核验学生；传输在事务外，权限撤销与新建记录按数据库提交顺序处理。
- Wrong：创建撞号就自动提权，或转换冲突后继续提交缓存学院；重建账号、重置密码以规避工号唯一约束。
- Correct：撞号只引导找到原教师；校管显式确认，锁内复核学院快照及角色/启停状态，冲突先刷新，不改变同一账号的凭据和指导关系。
