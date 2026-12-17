# 手册上标引用字体检查

日期：2026-12-17

## 目标与范围

手册中的 `[n]` 数字引用使用论文正文相同的字体、字号和上标判定，并显示论文已有引用批注文案。不得把论文正文引用顺序、文末对应或句末位置规则扩展到手册。

## Source of Truth 与数据流

- 规范与判定：`format-rules` 的 `CitationFormatChecker`；要求 Times New Roman、24 半点、`superscript`，证据未知时 REVIEW，已知不符时 FAIL。
- 批注文案：`CitationFormatComments`，文案来源为论文原 `CommentWriter` 引用批注。
- 论文调用：`CitationRuleModule` 继续负责论文正文候选和关系规则，引用格式判断委派给共享 checker。
- 手册调用：`HandbookDocxReader` 解析 DOCX run/样式字体槽与 `vertAlign`；`HandbookInspector` 映射共享 `RunModel`，普通正文检查排除引用标记并单独运行共享引用格式检查；结果映射为 `CITE-01` issue 并按已有段落 location 交由批注生成器。

成功标准：同一 run 内或跨 run 的 `[n]`，只要字体/字号/上标有已知错误，就产生共享 `CITE-01` FAIL；证据完整且正确时 PASS；缺失证据且没有已知错误时 REVIEW；引用不重复产生普通 `BODY-FONT/BODY-SIZE` 发现。

## 已观察证据与验证

原稿旁的 `paragraph-evidence.json` 显示 16 个手册上标引用解析为 ASCII/hAnsi Calibri、eastAsia 宋体、24 半点、`superscript`。旧手册格式链已能将其报为普通 BODY-FONT FAIL；缺口是没有论文同源的 CITE-01 引用格式诊断，且普通正文规则会重复归类引用。

## 验证记录（2026-12-17）

- `rtk mvn -f pom.xml -pl backend,platform-backend -am test '-Dtest=HandbookInspectorTest,CitationFormatCheckerTest,CitationRuleModuleTest,CommentWriterTest,BodyFormatRuleCheckerTest' '-Dsurefire.failIfNoSpecifiedTests=false' -q` 通过，覆盖共享规则、论文引用规则/文案、正文引用排除和手册检查路径。
- 手册 Reader→Inspector 回归 fixture 使用 ASCII/hAnsi Calibri、24 半点、上标，并把 `[10]` 拆成三个 run；检查结果必须是 CITE-01 FAIL，且不重复生成同位置 BODY-FONT。`HandbookInspectorTest` 定向复跑通过。
- 只读复查旧批注文档“陈卜源-批注后的手册-同段多项错误独立批注.docx”，新规则识别出 10 条 CITE-01 FAIL，确认真实 DOCX 的引用 run 能进入共享检查路径。旧文件原有 362 条批注，未被覆盖。
- 另存 `陈卜源-批注后的手册-上标字体规则修复.docx`，保留原有批注并追加 10 条同源引用字体批注；已核对新文档为 372 条批注，10 条新文案均存在，且 10 组批注范围/结束/引用标记都锚定到包含方括号数字引用的正文段落。
- 未找到该资料目录下陈卜源的原始未批注文档，因此本轮的单文件结果是在旧批注 DOCX 上追加新规则结果，不是从原稿全量重新生成；也未在 Word/WPS 中目视核对。单测与 OOXML 结构检查不替代原稿验收。
