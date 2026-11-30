# 后端 index

本项目规范以 [平台契约](../platform-contract.md) 为权威，开发前阅读全部接口、数据流、权限与验收约束。

跨模块变更还须阅读 [平台权限与任务可靠性](platform-reliability.md)。

教师名单新增、导入和统计遵守 [教师名单接口契约](teacher-roster-contract.md)。

学院账号、专业目录和删除语义遵守 [学院账号与专业目录契约](college-account-contract.md)。

章节另起一页的识别、版面证据和批注遵守 [章节分页契约](chapter-pagination-evidence.md)。

符号公式、必需章节、日历单位与续表版面判定遵守 [论文规则证据边界](rule-evidence-boundaries.md)。

参考文献分类字段、分条、出版年页字段和对应批注遵守 [参考文献类型与出版字段契约](reference-publication-fields.md)。

- 后端：审核引擎保持在 backend；账号、提交、COS与队列属于 platform-backend。JPA负责查询，Flyway负责schema，不混写到controller。
- 前端：React TypeScript Vite，路由负责组合，API与Query集中处理服务状态。沿用CSS体系，不引入第二套UI框架。
- 数据：PostgreSQL保存账号、提交和专业目录；UTC时间、字符串ID，未知统计为null。不得把失败或未审核显示为零问题通过。
- 权限：每个请求以数据库用户/导师关系为准，学生本人和当前导师可看论文。学院管理员可兼任导师，仅访问本人指导且同院学生；校级管理员不能读取论文。管理权限不授予全院论文访问能力。首次改密由后端限制。
- 错误：中文稳定错误码和requestId，技术细节只入日志；不记录密码、cookie、COS密钥或论文正文。
- 验证：真实PostgreSQL集成测试、引擎Maven全量、前端test/build与浏览器流程；外部COS不能用stub结果冒充真实验收。
- 变更：限定模块边界，沿用统一envelope、分页和配置；测试结果与未验证事项写入任务check记录。
