# 论文与手册共享参考文献规则核查

日期：2026-12-17

## 规则来源与结论

- 参考文献字段、编号、数量和格式规则集中在 `format-rules/.../ReferenceRules.java`；论文报告与批注文案统一走 `ReferenceRuleComments`，`RuleDescriptions` 和 `CommentWriter` 将其作为参考文献规则的唯一文案来源。手册应复用这套规则和原批注文案，不再另写规范。
- 共用规则覆盖类型标识（REF-02）、文献条目与正文引用关系/唯一编号（REF-03）、分类字段及页码范围空格（REF-04）、至少 10 篇（REF-05）、从 1 连续编号及编号后一个普通半角空格（REF-07），以及参考文献中文/全角标点字体（宋体）、字母数字/半角标点字体（Times New Roman）、小四字号和 1.5 倍行距。
- 手册没有正文可用于证明引用对应及首次引用顺序，因此这些依赖正文的 REF-03 检查不应在手册运行；集合内部的重复编号检查仍保留。
- 参考文献对括号没有统一全角/半角宽度要求。论文规则要求报纸版次用圆括号；现有解析规则接受 ASCII `(...)` 与全角 `（...）`。类型标识和期刊卷期解析也接受已有的半角/全角形式。不要新增括号宽度规则。
- 字体检查按 Word 字体槽检查中文/全角标点与 ASCII 半角标点；此要求针对字符字体，不代表将标点或括号转换成特定宽度。

## 已定位的问题与修复

- 移出旧后端模块时，backend 源码还留有旧版 `ReferenceEntryModel`。编译时它遮蔽共享模块的新模型，产生 16 参数构造器的 `NoSuchMethodError`。已删除这份重复源码。
- 论文 `Docx4jDocumentParser` 原先取得 `ReferenceParseResult` 后只保存 `entries()`，把 `unparsed()` 丢掉；`ReferenceAuditRuleModule` 又固定传空列表。因此无法解析的非空候选不会使 REF-05 进入 REVIEW。已将 `unparsedReferences` 加到 `ParsedDocument`，论文 parser 保留证据，adapter 传给共享 audit，并添加合成 DOCX → parser → RuleEngine 集成回归测试。

## 验证状态

- 第一次定向 clean 测试运行 686 项，唯一失败是 owner-pair SHA-256 固定值随模块 owner 迁移变化；已更新为当前 owner map 值。
- 第二轮定向 Maven 验证退出码为 0；backend 与 format-rules 的 Surefire XML 共 697 tests、0 failures、0 errors。命令为：

  ```powershell
  rtk mvn -f pom.xml -pl backend -am test '-Dtest=Docx4jDocumentParserTest,Reference*Test,RuleCatalogOwnerMappingTest,RuleExecutionEvidenceTest,RuleEngineTest' '-Dsurefire.failIfNoSpecifiedTests=false' -q
  ```

- 未运行手册原始文件的端到端检测；自动化测试不能替代真实论文/手册业务验收。
