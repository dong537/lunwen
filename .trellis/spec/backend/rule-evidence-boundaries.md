# 论文规则的适用范围与证据边界

## 1. 范围与触发

适用于 `EquationParser`、`RequiredSectionRuleChecker`、`TableRuleChecker`、`TableRuleModule` 及对应报告/批注。防止把变量说明当独立公式、把日历时间当物理时长、借同页其他表头证明续表，或让批注文案提出规则未要求的修改。

## 2. 接口与职责

- `EquationParser` 保留 `EquationModel`、原始 `SourceAddress` 和结构化变量，仅依据明确的符号定义表证据调整 `standalone`。
- `RequiredSectionRuleChecker.evaluate(document, rules)` 保留论文类型识别；`REQUIRED_SECTION_MISSING` 仅针对参考文献、致谢。已有附录的总标题/字母分项一致性以及独立封面字段规则保留。
- `CommentWriter` 的 `TOC-REQUIRED-ENTRY` 建议复用 `RuleDescriptions.suggestion(result)`：只有正文已有附录而目录缺附录时要求补附录；缺页码只提示对应条目的页码，不能沿用固定补齐所有章节的文案。
- `RenderedLayoutEvidence.tablePagination(caption, headers, rows, continuationCaption)` 返回 `TablePaginationDecision(status, continuationPages, unknownReason)`；不读取或改写 DOCX，不负责学校规则。
- `TableRuleModule` 核对来源和对象清单，执行 `TAB-08`；renderer 映射与规则判断不得混为一层。

## 3. 数据与状态契约

- 原 DOCX 及其 SHA-256 是事实来源。只有 `matchesSource(document.sourceSha256())` 成立才消费版面证据；不改变生产版面分析开关或隔离要求。
- 单表跨页核对限主文档的内嵌普通表：表题在前、真实首行表头、无合并/嵌套/浮动、等列数、逐格可读普通文字、无图像/公式/文本框；表格、图片、公式清单完整且无诊断。原始段落须与各格文字完全核对。
- 表题全局唯一；全部数据行均须完整、唯一且有序匹配，同页行间不得夹其他内容。允许同页折行，不推断跨页拆行。续页的重复表头须紧邻首个数据行，续表文字须紧邻此表头（缺表头时紧邻数据行）；同页其他位置的同文内容不能借用，边界有歧义时为 `UNKNOWN`。
- 每个非 fragment 的普通物理表增加一个 `TAB-08` 版面候选，包括显式续表自身再次跨页；无 renderer 或无法可靠映射记 unknown，不能当 checked。显式续表另有表头比对候选，两种候选不可为保持旧数量而合并或隐去。
- 正式批注仍只从 `FAIL` 选择；`REVIEW` 和 unknown 不算通过，也不能通过改变统计筛选来消除误报。
- `TableParser` 按真实题注段落 `SourceAddress` 建立一对一归属；相邻浮动表的前后题注须联合消解，不能让同一段题注被两个独立物理表消费。不同段落即使表号相同也不能去重，真实重号应继续交给规则判断。表内首行题注优先；歧义关联保留 `captionText=null`、`layoutNeedsReview=true`，不能伪报缺题。
- `captionBefore` 仅记录 XML 顺序。表外题注与 `FLOATING`/`UNKNOWN` 表格的位置关系记 `TAB-03 / REVIEW`、覆盖 unknown；`INLINE_BODY` 的明确后置题注仍为 FAIL。表内题注的上下顺序不因整表浮动而失去证据。
- 编号连续性按 NFKC 和编号内空白归一化后的数值检查，题注格式仍核对原文。未分配题注只中止最近真实章节内的后续连续性判定，下一真实章恢复；已观察到的独立重号始终保留 FAIL。浮动位置 unknown 本身不使已知表号失效。

## 4. 判定与错误矩阵

| 条件 | 处理 |
| --- | --- |
| 明确“符号/变量”与“含义/说明/定义”表头、稳定列对应、同行有文字解释，OMML 仅一个标识符及可选上下标 | 保留对象但设非独立公式，不要求独立编号 |
| 等式、运算、函数、分式、数组、多对象、未知表头、空定义或不可读 OLE | 不适用上述豁免，保留原检查 |
| 明确日历表头，整列非占位值均为合法年月/日期，且至少一个有效值 | 不要求物理时长单位 |
| 非法月份/闰日、零年、混合日期与数值、缺列或重复表头 | 不应用日历豁免；其他物理量列独立检查 |
| 缺少结论、摘要、关键词、目录或无法识别正文起点 | 不由 `REQUIRED_SECTION_MISSING` 强制补写；已有内容的格式和目录对应仍检查 |
| 可靠版面证明续页首段数据前没有续表文字 | `TAB-08 / TABLE_CONTINUATION_LABEL_MISSING / FAIL` |
| 可靠版面证明续页未重复完整表头 | `TAB-08 / TABLE_CONTINUATION_REPEATED_HEADER_MISSING / FAIL` |
| 缺少版面、错哈希、重复/缺失/错序文字、复杂表或无效坐标 | 本候选 unknown，不制造缺标记硬错误 |

## 5. 正常、基础与异常示例

- 正常：符号表中的 `d_i` 对应“第 i 个样本距离”，保留变量对象但不要求 `(章-号)`；布局表内的 `z=2` 继续检查编号。
- 基础：`时间` 列为 `2022-01`、`2022-02`，不要求秒；同表温度列无单位仍报缺单位。
- 异常：续页前方出现相同表头，但与本表首行之间有其他正文，不能据此认定本表已重复表头。
- 四级标题批注保留实际数字，说明全角括号要求；不能固定要求数字 1，不能禁止实现允许的可选顿号。

## 6. 必须的验证

- `EquationParserTest` 和 `SymbolDefinitionEquationBoundaryTest`：正反结构、候选数、真实 DOCX→规则→正式批注回读；源文件及表格/OMML 不变。
- `TableRuleCheckerTest`：逐列合法日期、混合值、占位、非法日期及其他量的独立错误。
- `RequiredSectionRuleCheckerTest`、`ConclusionChapterPolicyTest`：仅参考文献/致谢必需，目录双向对应仍生效。
- `ContentsRequiredAnnotationTest`、`CommentWriterTest`：真实 DOCX 经正式规则与批注筛选后回读 `comments.xml`，覆盖无附录、已有附录漏目录、条目缺页码，核对建议与实际原因一致且论文文字不变。
- `LowerHeadingMarkerAnnotationTest`：不同实际数字、全角/半角括号及可选顿号，批注与规则同口径。
- `TablePaginationRuleTest`：每个续页、显式续表再次跨页、缺标记/缺表头、合法单页/跨页、错哈希、缺行/重行/乱序、非法几何、复杂表、同页无关表头反例及具体表号/页码批注回读。同锚点的缺标记和缺表头可按既有契约合并成一条物理批注，但两项建议和两项逻辑写入结果必须保留。合成几何必须标注，不能冒充真实论文排版验收。
- `TableParserTest`、`FloatingTableCaptionRuleTest`、`FloatingTableCaptionAnnotationTest`：前置/后置题注链、一对一歧义、独立同号、表内题注、已证拆片与下一独立表、真实跳号重号、未知位置覆盖、带旧批注的正式刷新链路。SEQ 域仍禁止，REF 交叉引用不得冒充 SEQ；核对原稿字节、表格内容和格式，不能只断言报告中没有错误。

## 7. 错误做法与正确做法

错误：看到 OMML 就要求独立编号；看到“时间”就要求秒；看到 `tblHeader` 就断言表已跨页；在整页任意位置找到相同表头便认定续表合规。

正确：按符号表和整列日历语义判定适用性，完整唯一地映射同源版面，缺证据时保留 unknown。缺续表批注锚定该页实际首个数据行的原始文字，并说明表号、页码和具体缺失项；不把“缺标记”写成“表头不一致”。
