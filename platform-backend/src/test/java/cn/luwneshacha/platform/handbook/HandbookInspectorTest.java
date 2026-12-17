package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Set;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandbookInspectorTest {
  @TempDir Path directory;
  @Test void checksTwoMaterialsAndSlicesProposalSectionsWithinMergedCell() throws Exception {
    var result = new HandbookInspector().inspect(docx(task("电影推荐系统") + proposal("电影推荐系统")));
    assertEquals(2,result.materials().size());
    assertEquals(HandbookResult.Overall.NO_ISSUES_IN_CHECKED_SCOPE,result.overall());
    assertEquals(0,result.problemCount());
    assertTrue(result.materials().stream().flatMap(material->material.issues().stream())
        .filter(issue->issue.ruleCode().contains("SIGN-"))
        .allMatch(issue->issue.status()==HandbookResult.RuleStatus.PASS),"已明确填写文字的签名字段应通过填写检查");
    assertTrue(result.materials().stream().allMatch(m->m.recognition()==HandbookResult.Recognition.FOUND));
  }
  @Test void standalonePunctuationUsesTheExistingThesisFontRuleBoundary() throws Exception {
    String wrongChineseParen="<w:p><w:r><w:t>开展系统设计</w:t></w:r>"+
        "<w:r><w:rPr><w:rFonts w:eastAsia=\"Times New Roman\"/></w:rPr><w:t>（</w:t></w:r>"+
        "<w:r><w:t>验证）</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),wrongChineseParen)+proposal("A")));
    var format= result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")).toList();
    assertEquals(1,format.size(),"全角中文标点独立 run 的字体应沿用论文正文规则并报 FAIL");
    assertTrue(format.getFirst().message().contains("中文改为宋体"),format.getFirst().message());
    assertEquals(1,result.problemCount());
  }
  @Test void superscriptCitationDigitsUseTheSameLatinFontRuleAsThesisBodyText() throws Exception {
    String citationRun="<w:r><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>"+
        "<w:sz w:val=\"24\"/><w:vertAlign w:val=\"superscript\"/></w:rPr>";
    String citation="<w:p><w:r><w:t>开展系统设计 </w:t></w:r>"+
        citationRun+"<w:t>[</w:t></w:r>"+citationRun+"<w:t>10</w:t></w:r>"+
        citationRun+"<w:t>]</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),citation)+proposal("A")));
    var fontIssue=result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().contains("CITE-01"))
        .findFirst().orElseThrow();
    assertEquals(HandbookResult.RuleStatus.FAIL,fontIssue.status());
    assertTrue(fontIssue.message().contains("Times New Roman"),fontIssue.message());
    assertEquals("正文引用编号格式",fontIssue.ruleName());
    assertTrue(result.materials().getFirst().issues().stream()
        .noneMatch(issue->issue.ruleName().equals("正文字体") && issue.location().equals(fontIssue.location())),
        "引用编号应由论文同源 CITE-01 规则检查，不能再重复归为普通 BODY-FONT");
  }
  @Test void referenceListUsesThesisRulesAndIsExcludedFromBodyIndentChecks() throws Exception {
    String reference="<w:p><w:pPr><w:ind w:firstLine=\"0\"/><w:spacing w:line=\"360\" w:lineRule=\"auto\"/></w:pPr>"+
        "<w:r><w:t>[1]&#160;作者. 期刊文章[J]. 期刊名，2024，10(2)：6-8.</w:t></w:r></w:p>";
    for(String heading:List.of("3.2 参考文献","五、参考文献","参考文献")) {
      String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
          p("三、预期结果")+p("实现系统")+p(heading)+reference);

      var result=new HandbookInspector().inspect(docx(task("A")+proposal));

      var referenceIssue=result.materials().get(1).issues().stream()
          .filter(issue->issue.ruleCode().contains("REF-07")).findFirst().orElseThrow();
      assertEquals(HandbookResult.RuleStatus.FAIL,referenceIssue.status(),heading);
      assertTrue(referenceIssue.location().contains("表格第 2 行"),referenceIssue.location());
      assertTrue(referenceIssue.message().contains("普通半角空格"),referenceIssue.message());
      assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,1,"REF-05").status(),
          "文献表只有一条时应按论文规则报告少于 10 篇");
      assertTrue(result.materials().get(1).issues().stream()
          .filter(issue->issue.ruleCode().startsWith("HB-PROP-FORMAT-"))
          .noneMatch(issue->issue.location().equals(referenceIssue.location())),
          "参考文献段落不得收到正文缩进或正文行距批注");
    }
  }
  @Test void unparsedReferenceTextIsReviewInsteadOfBeingSilentlyAccepted() throws Exception {
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+p("五、参考文献")+p("请结合文献查阅要求完成综述。"));

    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    var review=result.materials().get(1).issues().stream()
        .filter(issue->issue.ruleCode().contains("REF-REVIEW") && issue.status()==HandbookResult.RuleStatus.REVIEW)
        .findFirst().orElseThrow();
    assertTrue(review.location().contains("表格第 2 行"),review.location());
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(issue->issue.ruleCode().equals("REF-05") && issue.status()==HandbookResult.RuleStatus.FAIL),
        "未解析条目使篇数证据不完整，不能误报少于 10 篇");
    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-05").status());
    assertTrue(issue(result,1,"REF-05").location().contains("第 8 段"));
    assertEquals(0,result.problemCount());
  }
  @Test void missingCategoryDoesNotMakeTheConfirmedEntryCountUnknown() throws Exception {
    StringBuilder references=new StringBuilder();
    for(int number=1;number<=10;number++)
      references.append(p("["+number+"] 作者. 无类型的文献题名. 刊名，2024."));

    var result=new HandbookInspector().inspect(docx(task("A")+proposalWithReferences(references.toString())));

    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,1,"REF-02").status());
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().startsWith("REF-05")),
        "10 条明确编号的文献即使类别缺失也满足篇数要求");
  }
  @Test void referenceCollectionRulesCheckMissingTypesAndDuplicateNumbers() throws Exception {
    String references=p("3.2 参考文献")+
        p("[1] 作者. 无类型的文献题名. 刊名，2024.")+
        p("[1] 作者. 期刊文章[J]. 期刊名，2024，10(2)：6-8.");
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+references);

    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,1,"REF-02").status());
    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,1,"REF-03").status());
    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,1,"REF-05").status());
  }
  @Test void referenceSectionWithoutHeadingIsReviewedAtTheProposalTitle() throws Exception {
    var result=new HandbookInspector().inspect(docx(task("A")+proposal("A")));

    var count=issue(result,1,"REF-05");
    assertEquals(HandbookResult.RuleStatus.REVIEW,count.status());
    assertEquals("正文块 3",count.location(),"缺少文献表时锚定真实开题报告标题，而不伪造文献段落锚点");
    assertFalse(count.message().contains("数量不足"),"范围未知时不能同时宣称已确定篇数不足");
  }
  @Test void explicitlyEmptyReferenceSectionFailsTheMinimumCountAtItsHeading() throws Exception {
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+p("五、参考文献"));

    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    var count=issue(result,1,"REF-05");
    assertEquals(HandbookResult.RuleStatus.FAIL,count.status());
    assertTrue(count.location().contains("表格第 2 行"),count.location());
  }
  @Test void referenceOutlineAndContiguousBibliographyBeforeSignatureIdentifyMissingHeading() throws Exception {
    StringBuilder references=new StringBuilder();
    for(int number=1;number<=11;number++)
      references.append(p("["+number+"] 作者"+number+". 文献题名"+number+
          "[J]. 学术期刊，2024，10("+(number%9+1)+")：6-8."));
    String declaration=p("毕业论文报告提纲在最后附上致谢与参考文献");
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+declaration+references);
    Path source=docx(task("A")+proposal);
    List<String> referenceLocations=new HandbookDocxReader().read(source).stream()
        .flatMap(block->block.lines().stream())
        .filter(line->line.text().matches("\\[\\d+\\].*"))
        .map(HandbookDocxReader.Line::location).toList();

    var result=new HandbookInspector().inspect(source);

    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().contains("REF-05") && item.status()==HandbookResult.RuleStatus.REVIEW),
        "提纲声明、11条连续可解析文献和紧邻签名字段能唯一确定文献范围");
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().startsWith("REF-07") && item.status()==HandbookResult.RuleStatus.REVIEW));
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().startsWith("HB-PROP-FORMAT-") &&
            referenceLocations.contains(item.location())),
        "识别为参考文献的段落不得同时按开题正文生成格式问题");
  }
  @Test void referenceOutlineWithoutSignatureBoundaryDoesNotGuessReferenceRange() throws Exception {
    StringBuilder references=new StringBuilder();
    for(int number=1;number<=11;number++)
      references.append(p("["+number+"] 作者"+number+". 文献题名"+number+
          "[J]. 学术期刊，2024，10("+(number%9+1)+")：6-8."));
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+p("毕业论文报告提纲在最后附上致谢与参考文献")+
            references+p("尚未到签名栏的普通内容"));

    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-05").status(),
        "没有签名表单边界时不能把文末候选段落猜成参考文献范围");
  }
  @Test void decimalWordAutomaticNumberingIsPassedToTheThesisReferenceParser() throws Exception {
    String references=p("五、参考文献")+
        numberedReference(7,"作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8.")+
        numberedReference(7,"作者乙. 另一题名[J]. 学术期刊，2024，10(3)：9-12.");
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+references);

    var result=new HandbookInspector().inspect(numberedDocx(task("A")+proposal,decimalNumbering(1)));

    assertTrue(result.materials().get(1).issues().stream().noneMatch(item->item.ruleCode().equals("REF-07")),
        "简单十进制自动编号 1、2 应按论文编号规则解析，不得误报缺号");
  }
  @Test void bracketAutomaticNumberingWithTrailingLevelTextSpaceIsParsed() throws Exception {
    StringBuilder references=new StringBuilder(p("五、参考文献"));
    for(int number=1;number<=10;number++)
      references.append(numberedReference(7,"作者"+number+". 文献题名"+number+
          "[J]. 学术期刊，2024，10("+(number%9+1)+")：6-8."));
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+references);
    String numbering=decimalNumbering(1)
        .replace("w:lvlText w:val=\"%1.\"","w:lvlText w:val=\"[%1] \"")
        .replace("w:suff w:val=\"space\"","w:suff w:val=\"nothing\"");

    var result=new HandbookInspector().inspect(numberedDocx(task("A")+proposal,numbering));

    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().startsWith("REF-07") && item.status()==HandbookResult.RuleStatus.REVIEW),
        "[%1] 后的一个普通空格是合法的 Word 编号格式，必须解析其连续编号");
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().startsWith("REF-05") && item.status()==HandbookResult.RuleStatus.REVIEW),
        "可解析的十条自动编号文献应形成完整篇数证据");
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().startsWith("REF-07") && item.status()==HandbookResult.RuleStatus.FAIL),
        "[1]…[10] 连续编号且一个普通空格应通过同源编号规则");
  }
  @Test void automaticNumberingPolicyCoversBodyAndReferencesWithoutReplacingReferenceContinuity() throws Exception {
    StringBuilder references=new StringBuilder(p("五、参考文献"));
    for(int number=1;number<=10;number++)
      references.append(numberedReference(8,"作者"+number+". 文献题名"+number+
          "[J]. 学术期刊，2024，10("+(number%9+1)+")：6-8."));
    String task=task("A").replace(p("开展系统设计"),numberedReference(7,"补充说明，普通正文内容。"));
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+references);
    String numbering=decimalNumbering(1).replace("</w:numbering>",
        "<w:num w:numId=\"8\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>");

    var result=new HandbookInspector().inspect(numberedDocx(task+proposal,numbering));
    var taskIssues=result.materials().get(0).issues().stream()
        .filter(item->item.ruleCode().endsWith("NUMBERING-01")).toList();
    var proposalIssues=result.materials().get(1).issues().stream()
        .filter(item->item.ruleCode().contains("NUMBERING-01")).toList();

    assertEquals(1,taskIssues.size(),"普通正文中的一个自动列表段落必须执行全文自动编号规则");
    assertEquals(HandbookResult.RuleStatus.FAIL,taskIssues.getFirst().status());
    assertEquals(10,proposalIssues.size(),"每个自动编号参考文献都必须独立执行全文自动编号规则");
    assertTrue(proposalIssues.stream().allMatch(item->item.status()==HandbookResult.RuleStatus.FAIL));
    assertEquals(11,java.util.stream.Stream.concat(taskIssues.stream(),proposalIssues.stream())
        .map(HandbookResult.Issue::location).distinct().count());
    assertTrue(result.materials().get(1).issues().stream().noneMatch(item->item.ruleCode().startsWith("REF-07") &&
        item.status()==HandbookResult.RuleStatus.FAIL),"编号连续性规则仍须独立通过");
  }
  @Test void sequenceAndListNumberFieldsAreNumberingEvidenceButDeletedOrLiteralTextIsNot() throws Exception {
    String sequence="<w:p><w:r><w:fldSimple w:instr=\" SEQ Figure \\* ARABIC\"><w:r><w:t>1</w:t>"+
        "</w:r></w:fldSimple><w:t> 图题</w:t></w:r></w:p>";
    String listnum="<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"+
        "<w:r><w:instrText xml:space=\"preserve\"> LISTNUM </w:instrText></w:r>"+
        "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>1.</w:t></w:r>"+
        "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r><w:r><w:t> 列表说明</w:t></w:r></w:p>";
    String deleted="<w:p><w:del><w:r><w:instrText> AUTONUM </w:instrText><w:t>1</w:t></w:r></w:del>"+
        "<w:r><w:t>保留段落</w:t></w:r></w:p>";
    String task=task("A").replace(p("开展系统设计"),sequence)
        .replace(p("掌握数据库"),listnum).replace(p("完成软件"),deleted)
        .replace(p("三月至六月"),p("正文中出现 SEQ Figure 字样"));

    var result=new HandbookInspector().inspect(docx(task+proposal("A")));
    var issues=result.materials().getFirst().issues().stream()
        .filter(item->item.ruleCode().contains("NUMBERING-01")).toList();

    assertEquals(2,issues.size(),"fldSimple SEQ 和 instrText LISTNUM 各产生一条规则，删除域与普通文字不算证据");
    assertTrue(issues.stream().allMatch(item->item.status()==HandbookResult.RuleStatus.FAIL));
    assertTrue(issues.stream().anyMatch(item->item.message().contains("保留此处显示的序号")),issues.toString());
  }
  @Test void numberingFieldsJoinInstructionRunsWithinTheirOwnFieldBoundaries() throws Exception {
    String splitSequence="<w:p>"+complexField(instruction(" SE")+instruction("Q Figure"),"1")+
        "<w:r><w:t> 图题</w:t></w:r></w:p>";
    String splitListnum="<w:p>"+complexField(instruction(" LIST")+instruction("NUM "),"1.")+
        "<w:r><w:t> 列表说明</w:t></w:r></w:p>";
    String nested="<w:p>"+complexField(instruction(" IF ")+
        complexField(instruction(" SE")+instruction("Q Figure"),"1")+instruction(" = 1"),"序号说明")+
        "</w:p>";
    String separateFields="<w:p>"+complexField(instruction(" SE"),"S")+
        complexField(instruction("Q Figure"),"Q")+"<w:r><w:t> 普通段落</w:t></w:r></w:p>";
    String task=task("A").replace(p("开展系统设计"),splitSequence)
        .replace(p("掌握数据库"),splitListnum).replace(p("完成软件"),nested)
        .replace(p("三月至六月"),separateFields);

    var result=new HandbookInspector().inspect(docx(task+proposal("A")));
    var issues=result.materials().getFirst().issues().stream()
        .filter(item->item.ruleCode().contains("NUMBERING-01")).toList();

    assertEquals(3,issues.size(),"SEQ/LISTNUM 指令跨 run 和嵌套字段必须识别，独立字段之间不得拼接指令");
    assertTrue(issues.stream().allMatch(item->item.status()==HandbookResult.RuleStatus.FAIL));
    assertEquals(3,issues.stream().map(HandbookResult.Issue::location).distinct().count());
  }
  @Test void inactiveInstructionsAndFieldResultsDoNotBecomeNumberingEvidence() throws Exception {
    String sequence=complexField(instruction(" SEQ Figure "),"1");
    String inactive="<w:p><w:del>"+sequence+"</w:del><w:moveFrom>"+sequence+
        "</w:moveFrom><w:r><w:delInstrText> SEQ Figure </w:delInstrText><w:t>保留正文</w:t></w:r></w:p>";
    String resultInstruction="<w:p>"+fieldChar("begin")+instruction(" REF figure ")+
        fieldChar("separate")+instruction(" SEQ Figure ")+"<w:r><w:t>交叉引用显示文本</w:t></w:r>"+
        fieldChar("end")+"</w:p>";
    String literal="<w:p>"+instruction(" SEQ Figure ")+"<w:r><w:t>正文中的域代码文字</w:t></w:r></w:p>";
    String alternate="<w:p><mc:AlternateContent xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\">"+
        "<mc:Choice Requires=\"w\">"+sequence+"</mc:Choice><mc:Fallback>"+sequence+
        "</mc:Fallback></mc:AlternateContent><w:r><w:t>兼容内容之外的正文</w:t></w:r></w:p>";
    String task=task("A").replace(p("开展系统设计"),inactive)
        .replace(p("掌握数据库"),resultInstruction).replace(p("完成软件"),literal)
        .replace(p("三月至六月"),alternate);

    var result=new HandbookInspector().inspect(docx(task+proposal("A")));

    assertTrue(result.materials().getFirst().issues().stream()
        .noneMatch(item->item.ruleCode().contains("NUMBERING-01")),
        "删除、移出、兼容分支、无字段边界和字段结果区中的指令文字均不能冒充活动自动编号");
  }
  private static String instruction(String value) {
    return "<w:r><w:instrText xml:space=\"preserve\">"+value+"</w:instrText></w:r>";
  }
  private static String fieldChar(String type) {
    return "<w:r><w:fldChar w:fldCharType=\""+type+"\"/></w:r>";
  }
  private static String complexField(String instruction,String result) {
    return fieldChar("begin")+instruction+fieldChar("separate")+"<w:r><w:t>"+result+
        "</w:t></w:r>"+fieldChar("end");
  }
  @Test void automaticNumberingWithUnsupportedLevelTextRemainsReview() throws Exception {
    String proposal=proposalWithReferences(numberedReference(7,
        "作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8."));
    String numbering=decimalNumbering(1)
        .replace("w:lvlText w:val=\"%1.\"","w:lvlText w:val=\"[% 1] x\"");

    var result=new HandbookInspector().inspect(numberedDocx(task("A")+proposal,numbering));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-07").status(),
        "只有可解析的编号 token 及其受支持后缀才可推算自动编号");
  }
  @Test void multilevelNumberingUsesItsExplicitLevelZeroForReferenceNumberRules() throws Exception {
    String references=p("五、参考文献")+
        numberedReference(7,"作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8.");
    String proposal=proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+references);

    String numbering=decimalNumberingWithType("multilevel",1).replace(
        "</w:lvl></w:abstractNum>","</w:lvl><w:lvl w:ilvl=\"1\"><w:start w:val=\"1\"/>"+
        "<w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.%2\"/>"+
        "<w:suff w:val=\"tab\"/></w:lvl></w:abstractNum>");
    var result=new HandbookInspector().inspect(numberedDocx(task("A")+proposal,numbering));

    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(item->item.ruleCode().equals("REF-07")),
        "唯一且明确的零级即使来自多级定义，也应按真实定义核验");
  }
  @Test void nonzeroMultilevelReferenceNumberRemainsReview() throws Exception {
    String paragraph=numberedReference(7,
        "作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8.")
        .replace("<w:ilvl w:val=\"0\"/>","<w:ilvl w:val=\"1\"/>");
    var result=new HandbookInspector().inspect(numberedDocx(task("A")+
        proposalWithReferences(paragraph),decimalNumberingWithType("multilevel",1)));
    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-07").status(),
        "非零编号级别不能套用零级标签和间距规则");
  }
  @Test void nestedTableReferenceHeadingAndEntriesAreScannedWithRealSourceAnchors() throws Exception {
    String reference="<w:tbl>"+cell(p("五、参考文献")+
        p("[1] 作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8."))+"</w:tbl>";
    String proposal=proposal("A").replace(p("实现系统"),reference);
    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    var count=issue(result,1,"REF-05");
    assertEquals(HandbookResult.RuleStatus.FAIL,count.status(),
        "nested reference heading should be found, then one parsed entry should fail the minimum count");
    assertTrue(count.location().contains("嵌套表格"),count.location());
  }
  @Test void automaticNumberingStartAndOverrideReachTheThesisContinuityRule() throws Exception {
    String proposal=proposalWithReferences(numberedReference(7,
        "作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8."));
    String overridden=decimalNumbering(1).replace("</w:num>",
        "<w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"3\"/></w:lvlOverride></w:num>");
    for(String numbering:List.of(decimalNumbering(3),overridden)) {
      var result=new HandbookInspector().inspect(numberedDocx(task("A")+proposal,numbering));
      assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,1,"REF-07").status(),
          "已确定自动编号从 3 开始时应按论文连续编号要求报告错误");
    }
  }
  @Test void invalidAutomaticNumberingStartIsReviewInsteadOfBeingAssumedOne() throws Exception {
    String proposal=proposalWithReferences(numberedReference(7,
        "作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8."));
    String numbering=decimalNumbering(1).replace("<w:start w:val=\"1\"/>","<w:start w:val=\"broken\"/>");

    var result=new HandbookInspector().inspect(numberedDocx(task("A")+proposal,numbering));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-07").status());
  }
  @Test void missingNumberingRelationshipIsReviewInsteadOfAMissingManualNumber() throws Exception {
    String proposal=proposalWithReferences(numberedReference(7,
        "作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8."));

    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-07").status());
  }
  @Test void replacementLevelDoesNotMakeMultilevelNumberingCertain() throws Exception {
    String proposal=proposalWithReferences(numberedReference(7,
        "作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8."));
    String numbering=decimalNumberingWithType("multilevel",1).replace("</w:num>",
        "<w:lvlOverride w:ilvl=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/>"+
        "<w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/><w:suff w:val=\"space\"/>"+
        "</w:lvl></w:lvlOverride></w:num>");

    var result=new HandbookInspector().inspect(numberedDocx(task("A")+proposal,numbering));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-07").status());
  }
  @Test void defaultStyleAutomaticNumberingRemainsReviewWhenItsCounterCannotBeResolved() throws Exception {
    String styles=defaultStyles().replace("</w:styles>",
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:pPr>"+
        "<w:numPr><w:numId w:val=\"7\"/></w:numPr></w:pPr></w:style></w:styles>");

    var result=new HandbookInspector().inspect(docx(task("A")+proposalWithReferences(
        p("作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8.")),styles));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-07").status());
  }
  @Test void duplicateDefaultStylesDoNotTurnUnknownNumberingIntoMissingManualNumbers() throws Exception {
    String styles=defaultStyles().replace("</w:styles>",
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"/>"+
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Numbered\"><w:pPr>"+
        "<w:numPr><w:numId w:val=\"7\"/></w:numPr></w:pPr></w:style></w:styles>");

    var result=new HandbookInspector().inspect(docx(task("A")+proposalWithReferences(
        p("作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8.")),styles));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"REF-07").status());
  }
  @Test void knownReferenceFontErrorIsKeptWhenAnotherEntryHasUnknownFonts() throws Exception {
    String wrong="<w:p><w:r><w:rPr><w:rFonts w:ascii=\"Arial\"/></w:rPr>"+
        "<w:t>[1] 作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8.</w:t></w:r></w:p>";
    String unknown="<w:p><w:r><w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\"/></w:rPr>"+
        "<w:t>[2] 作者乙. 文献题名[J]. 学术期刊，2024，10(3)：9-12.</w:t></w:r></w:p>";

    var result=new HandbookInspector().inspect(docx(task("A")+proposalWithReferences(wrong+unknown)));

    var failure=issue(result,1,"REF-FONT");
    var review=issue(result,1,"REF-FONT-REVIEW");
    assertEquals(HandbookResult.RuleStatus.FAIL,failure.status());
    assertEquals(HandbookResult.RuleStatus.REVIEW,review.status());
    assertTrue(failure.location().contains("第 8 段"),failure.location());
    assertFalse(failure.location().contains("第 9 段"),"未知字体段落不得进入错误批注锚点");
    assertTrue(review.location().contains("第 9 段"),review.location());
    assertTrue(failure.message().contains("Times New Roman"),failure.message());
  }
  @Test void repeatedReferenceErrorsKeepOneIssuePerRuleAndSourceParagraph() throws Exception {
    Path source=docx(task("A")+proposalWithReferences(repeatedReferenceErrors()));
    var result=new HandbookInspector().inspect(source);
    var targetLocations=new HandbookDocxReader().read(source).stream()
        .flatMap(block->block.lines().stream())
        .filter(line->line.text().startsWith("[1] ") || line.text().startsWith("[2] "))
        .map(HandbookDocxReader.Line::location).collect(java.util.stream.Collectors.toSet());

    for(String rule:List.of("REF-FONT","REF-04")) {
      var failures=result.materials().get(1).issues().stream()
          .filter(item->item.status()==HandbookResult.RuleStatus.FAIL &&
              (item.ruleCode().equals(rule) || item.ruleCode().startsWith(rule+"-"))).toList();
      assertEquals(2,failures.size(),"each reference paragraph needs its own "+rule+" issue");
      assertEquals(targetLocations,failures.stream().map(HandbookResult.Issue::location)
          .collect(java.util.stream.Collectors.toSet()),"FAIL locations must be single source paragraphs");
    }
    var issues=result.materials().get(1).issues();
    assertEquals(issues.size(),issues.stream().map(HandbookResult.Issue::ruleCode).distinct().count());
    assertEquals(4,result.problemCount(),"multiple bad runs in one paragraph must share one rule issue");
  }
  @Test void referenceAsciiParenthesesUseTheThesisAsciiFontSlotRule() throws Exception {
    String entry="<w:p><w:r><w:t>[1] 作者. 期刊文章[J]. 期刊名，2024，10</w:t></w:r>"+
        "<w:r><w:rPr><w:rFonts w:ascii=\"宋体\" w:hAnsi=\"宋体\"/></w:rPr><w:t>(2)</w:t></w:r>"+
        "<w:r><w:t>：6-8.</w:t></w:r></w:p>";
    String proposal=proposal("A").replace(cell(signature("学生","张三")),
        cell(p("3.2 参考文献")+entry)+cell(signature("学生","张三")));

    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    var fontIssue=result.materials().get(1).issues().stream()
        .filter(issue->issue.ruleCode().contains("REF-FONT")).findFirst().orElseThrow();
    assertEquals(HandbookResult.RuleStatus.FAIL,fontIssue.status());
    assertTrue(fontIssue.message().contains("Times New Roman"),fontIssue.message());
    assertTrue(fontIssue.location().contains("表格第 3 行"),fontIssue.location());
    assertTrue(result.materials().get(1).issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-PROP-FORMAT-"))
        .noneMatch(issue->issue.location().equals(fontIssue.location())));
  }
  @Test void referenceParenthesisWidthsUseTheirExistingCharacterFontSlotsWithoutShapeRules() throws Exception {
    String entry="<w:p><w:r><w:t>[1] 作者. 期刊文章[J]. 期刊名，2024，10</w:t></w:r>"+
        "<w:r><w:rPr><w:rFonts w:ascii=\"宋体\" w:hAnsi=\"宋体\"/></w:rPr><w:t>(2)</w:t></w:r>"+
        "<w:r><w:rPr><w:rFonts w:eastAsia=\"Times New Roman\"/></w:rPr><w:t>（期）</w:t></w:r>"+
        "<w:r><w:t>：6-8.</w:t></w:r></w:p>";
    String proposal=proposal("A").replace(cell(signature("学生","张三")),
        cell(p("3.2 参考文献")+entry)+cell(signature("学生","张三")));

    var result=new HandbookInspector().inspect(docx(task("A")+proposal));

    var fontIssue=result.materials().get(1).issues().stream()
        .filter(item->item.ruleCode().equals("REF-FONT")).findFirst().orElseThrow();
    assertEquals(HandbookResult.RuleStatus.FAIL,fontIssue.status());
    assertTrue(fontIssue.message().contains("Times New Roman"),fontIssue.message());
    assertTrue(fontIssue.location().contains("表格第 3 行"),fontIssue.location());
    assertFalse(fontIssue.message().contains("括号统一"),"括号形态不得新增统一要求");
  }
  @Test void reportsEachFontSizeIndentAndLineSpacingFailureAtTheBodyParagraph() throws Exception {
    String wrong="<w:p><w:pPr><w:ind w:firstLine=\"360\"/><w:spacing w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>"+
        "<w:r><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:eastAsia=\"仿宋\"/><w:sz w:val=\"20\"/></w:rPr>"+
        "<w:t>开展系统设计 A1</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),wrong)+proposal("A")));
    var failures=result.materials().getFirst().issues().stream()
        .filter(item->item.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")).toList();
    assertEquals(4,failures.size(),"同段的四种错误必须各有独立结果，不能合并为一条");
    assertEquals(4,failures.stream().map(HandbookResult.Issue::ruleCode).distinct().count());
    assertEquals(1,failures.stream().map(HandbookResult.Issue::location).distinct().count());
    assertTrue(failures.stream().allMatch(issue->issue.status()==HandbookResult.RuleStatus.FAIL && !issue.message().contains("\n")));
    assertTrue(failures.stream().anyMatch(issue->issue.message().equals("正文：中文改为宋体，字母和数字改为 Times New Roman。")));
    assertTrue(failures.stream().anyMatch(issue->issue.message().equals("正文：字号调整为小四号。")));
    assertTrue(failures.stream().anyMatch(issue->issue.message().contains("首行缩进")));
    assertTrue(failures.stream().anyMatch(issue->issue.message().equals("正文行距不是 1.5 倍，请调整段落行距。")));
    assertEquals(4,result.problemCount());
  }
  @Test void twipIndentUsesTheActualBodySizeAsInTheThesisChecker() throws Exception {
    String body="<w:p><w:pPr><w:ind w:firstLine=\"560\"/></w:pPr>"+
        "<w:r><w:rPr><w:sz w:val=\"28\"/></w:rPr><w:t>开展系统设计</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),body)+proposal("A")));
    var failure=result.materials().getFirst().issues().stream()
        .filter(item->item.message().equals("正文：字号调整为小四号。" )).findFirst().orElseThrow();
    assertEquals("正文：字号调整为小四号。",failure.message());
    result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),body.replace("560","480"))+proposal("A")));
    assertTrue(result.materials().getFirst().issues().stream()
        .anyMatch(item->item.message().contains("首行缩进")));
  }
  @Test void missingIndentAndInvalidLineSpacingAreFailuresAsInTheThesisChecker() throws Exception {
    String styles=defaultStyles().replace("<w:ind w:firstLine=\"480\"/>","");
    String body="<w:p><w:pPr><w:spacing w:line=\"broken\"/></w:pPr><w:r><w:t>开展系统设计</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),body)+proposal("A"),styles));
    var failures=result.materials().getFirst().issues().stream()
        .filter(item->item.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-"))
        .filter(item->item.location().endsWith("第 2 行第 1 格，第 2 段")).toList();
    assertEquals(2,failures.size(),"行距和缺少首行缩进必须保留两条独立错误");
    assertTrue(failures.stream().anyMatch(issue->issue.message().contains("首行缩进")));
    assertTrue(failures.stream().anyMatch(issue->issue.message().equals("正文行距不是 1.5 倍，请调整段落行距。")));
  }

  @Test void repeatedBadRunsDoNotDuplicateTheSameParagraphRule() throws Exception {
    String wrong="<w:p><w:r><w:rPr><w:rFonts w:ascii=\"Arial\"/><w:sz w:val=\"20\"/></w:rPr><w:t>A</w:t></w:r>"+
        "<w:r><w:rPr><w:rFonts w:ascii=\"Arial\"/><w:sz w:val=\"20\"/></w:rPr><w:t>B</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),wrong)+proposal("A")));
    var failures=result.materials().getFirst().issues().stream()
        .filter(item->item.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")).toList();
    assertEquals(3,failures.size(),"两个 run 的相同字体和字号错误每种只写一条，其他段落错误也分别保留："+failures);
    assertTrue(failures.stream().anyMatch(issue->issue.message().equals("正文：中文改为宋体，字母和数字改为 Times New Roman。")));
    assertTrue(failures.stream().anyMatch(issue->issue.message().equals("正文：字号调整为小四号。")));
    assertTrue(failures.stream().anyMatch(issue->issue.message().contains("首行缩进")));
    assertEquals(3,result.problemCount());
  }
  @Test void checksAdvisorOpinionBodyButExcludesTitlesLabelsSignaturesAndLaterStages() throws Exception {
    String task=task("A").replace(p("本科生毕业设计（论文）任务书"),
        "<w:p><w:pPr><w:spacing w:line=\"240\"/></w:pPr><w:r><w:t>本科生毕业设计（论文）任务书</w:t></w:r></w:p>")
        .replace(p("一、研究的主要内容"),"<w:p><w:pPr><w:ind w:firstLine=\"0\"/></w:pPr><w:r><w:t>一、研究的主要内容</w:t></w:r></w:p>")
        .replace(p("学生（签名）："),"<w:p><w:pPr><w:spacing w:line=\"240\"/></w:pPr><w:r><w:t>学生（签名）：</w:t></w:r></w:p>");
    String proposal=proposal("A").replace(p("同意开题"),
        "<w:p><w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr><w:t>同意开题</w:t></w:r></w:p>");
    var result=new HandbookInspector().inspect(docx(task+proposal+
        p("本科生毕业设计（论文）中期检查表")+"<w:tbl>"+cell(p("后续阶段不能检查"))+"</w:tbl>"));
    assertTrue(result.materials().getFirst().issues().stream()
        .noneMatch(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-")));
    var advisor=result.materials().get(1).issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-PROP-FORMAT-FAIL-")).findFirst().orElseThrow();
    assertTrue(advisor.location().contains("表格第 4 行"));
    assertTrue(advisor.location().endsWith("第 2 段"));
  }
  @Test void reportsReviewWhenFontOrSizeCannotBeResolvedFromDocxStyles() throws Exception {
    String styles="<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"+
        "<w:docDefaults><w:pPrDefault><w:pPr><w:ind w:firstLine=\"480\"/>"+
        "<w:spacing w:line=\"360\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults></w:styles>";
    var result=new HandbookInspector().inspect(docx(task("A")+proposal("A"),styles));
    var reviews=result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-REVIEW-")).toList();
    assertFalse(reviews.isEmpty());
    assertTrue(reviews.stream().allMatch(issue->issue.status()==HandbookResult.RuleStatus.REVIEW));
    assertEquals(0,result.problemCount());
  }
  @Test void knownEnglishFontMismatchIsNotHiddenByAnUnknownChineseThemeFont() throws Exception {
    String body="<w:p><w:r><w:rPr><w:rFonts w:ascii=\"宋体\" w:hAnsi=\"宋体\" "+
        "w:eastAsiaTheme=\"minorEastAsia\"/></w:rPr><w:t>开展 ESP32 系统设计</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),body)+proposal("A")));

    var failure=result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")).findFirst().orElseThrow();
    assertEquals("正文：中文改为宋体，字母和数字改为 Times New Roman。",failure.message());
    assertTrue(failure.location().contains("表格第 2 行"),failure.location());
    assertEquals(1,result.problemCount());
  }
  @Test void correctEnglishFontWithAnUnknownChineseThemeFontRemainsReview() throws Exception {
    String body="<w:p><w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" "+
        "w:eastAsiaTheme=\"minorEastAsia\"/></w:rPr><w:t>开展 ESP32 系统设计</w:t></w:r></w:p>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),body)+proposal("A")));

    var review=result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-REVIEW-")).findFirst().orElseThrow();
    assertTrue(review.message().contains("字体"),review.message());
    assertTrue(review.location().contains("表格第 2 行"),review.location());
    assertEquals(0,result.problemCount());
  }
  @Test void resolvesBodyFormattingThroughParagraphStyleInheritance() throws Exception {
    String styled="<w:p><w:pPr><w:pStyle w:val=\"HandbookBody\"/></w:pPr><w:r><w:t>开展系统设计 A1</w:t></w:r></w:p>";
    String styles="<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"+
        "<w:style w:type=\"paragraph\" w:styleId=\"Normal\" w:default=\"1\"><w:pPr>"+
        "<w:ind w:firstLine=\"480\"/><w:spacing w:line=\"360\" w:lineRule=\"auto\"/>"+
        "</w:pPr><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"宋体\"/>"+
        "<w:sz w:val=\"24\"/></w:rPr></w:style>"+
        "<w:style w:type=\"paragraph\" w:styleId=\"HandbookBody\"><w:basedOn w:val=\"Normal\"/>"+
        "<w:rPr><w:rFonts w:eastAsia=\"SimSun\"/></w:rPr></w:style></w:styles>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),styled)+proposal("A"),styles));
    assertTrue(result.materials().getFirst().issues().stream()
        .noneMatch(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")));
  }
  @Test void omittedLineSpacingUsesWordDefaultSingleAndFailsTheThesisRule() throws Exception {
    String styles="<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults>"+
        "<w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"宋体\"/>"+
        "<w:sz w:val=\"24\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:ind w:firstLine=\"480\"/>"+
        "</w:pPr></w:pPrDefault></w:docDefaults></w:styles>";
    var result=new HandbookInspector().inspect(docx(task("A")+proposal("A"),styles));
    var reviews=result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-REVIEW-")).toList();
    assertTrue(reviews.stream().noneMatch(issue->issue.message().contains("行距")));
    assertTrue(result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-"))
        .anyMatch(issue->issue.message().contains("行距")));
  }
  @Test void brokenStyleReferenceCannotBeMaskedByDocumentDefaults() throws Exception {
    String styled="<w:p><w:pPr><w:pStyle w:val=\"BrokenBody\"/></w:pPr><w:r><w:t>开展系统设计</w:t></w:r></w:p>";
    String styles="<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults>"+
        "<w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"宋体\"/>"+
        "<w:sz w:val=\"24\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:ind w:firstLine=\"480\"/>"+
        "<w:spacing w:line=\"360\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"+
        "<w:style w:type=\"paragraph\" w:styleId=\"BrokenBody\"><w:basedOn w:val=\"MissingBodyStyle\"/>"+
        "</w:style></w:styles>";
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),styled)+proposal("A"),styles));
    var review=result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-REVIEW-")).toList();
    assertFalse(review.isEmpty(),"unresolved style references make computed formatting uncertain");
    assertTrue(result.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-"))
        .noneMatch(issue->issue.location().contains("第 2 格")));
  }
  @Test void mergedHandbookOnlyChecksTaskAndProposalAndUsesLaterStagesAsBoundaries() throws Exception {
    String laterStages = p("本科生毕业设计（论文）中期检查表") +
        p("本科生毕业设计（论文）指导记录") +
        p("本科生毕业设计（论文）指导教师评语") +
        p("本科生毕业设计（论文）评阅教师评语") +
        p("本科生毕业设计（论文）答辩记录表") +
        p("本科生毕业设计（论文）答辩小组评语") +
        p("本科生毕业设计（论文）成绩汇总表") +
        "<w:tbl>" + cell(p("一、研究的主要内容") + p("后续阶段内容不能污染任务书")) + "</w:tbl>";
    var result = new HandbookInspector().inspect(docx(task("A") + proposal("A") + laterStages));

    assertEquals(2, result.materials().size());
    assertEquals(Set.of(HandbookResult.MaterialType.TASK_ASSIGNMENT, HandbookResult.MaterialType.PROPOSAL),
        result.materials().stream().map(HandbookResult.Material::type).collect(java.util.stream.Collectors.toSet()));
    assertEquals(0, result.problemCount());
    assertEquals(HandbookResult.RuleStatus.PASS, issue(result, 0, "HB-TASK-02").status());
    assertEquals(HandbookResult.RuleStatus.PASS, issue(result, 1, "HB-PROP-02").status());
    assertTrue(result.materials().stream().flatMap(m -> m.issues().stream())
        .noneMatch(i -> i.message().contains("未检查")));
  }
  @Test void aggregatesEveryTopLevelTableWithinEachCheckedMaterial() throws Exception {
    String task = p("本科生毕业设计（论文）任务书") +
        "<w:tbl>" + cell(p("论文题目") + p("A") + p("一、研究的主要内容") + p("开展系统设计")) + "</w:tbl>" +
        "<w:tbl>" + cell(p("二、涉及的知识和基本要求") + p("掌握数据库")) + "</w:tbl>" +
        "<w:tbl>" + cell(p("三、预期目标") + p("完成软件") + p("四、进度安排") + p("三月至六月") +
            signature("学生","张三") + signature("指导教师","李四") + signature("系主任","王五")) + "</w:tbl>";
    String proposal = p("本科生毕业设计（论文）开题报告") +
        "<w:tbl>" + cell(p("论文题目") + p("A") + p("一、文献综述") + p("综述内容")) + "</w:tbl>" +
        "<w:tbl>" + cell(p("二、拟采取的研究方法及技术路线") + p("实验方法") + p("三、预期结果") + p("实现系统")) + "</w:tbl>" +
        "<w:tbl>" + cell(signature("学生","张三") +
            p("指导教师意见：") + p("同意开题") + signature("指导教师","李四")) + "</w:tbl>";

    var result = new HandbookInspector().inspect(docx(task + proposal));

    assertTrue(result.materials().stream().allMatch(m -> m.recognition() == HandbookResult.Recognition.FOUND));
    assertEquals(0, result.problemCount());
    assertTrue(result.materials().stream().flatMap(m -> m.issues().stream())
        .filter(i -> i.ruleCode().startsWith("HB-TASK-") || i.ruleCode().startsWith("HB-PROP-"))
        .filter(i -> !i.ruleCode().contains("SIGN"))
        .allMatch(i -> i.status() == HandbookResult.RuleStatus.PASS));
  }
  @Test void contentsEntriesAreNotMaterialsAndMissingMaterialIsIncomplete() throws Exception {
    var result=new HandbookInspector().inspect(docx(p("目录")+p("本科生毕业设计（论文）任务书 1")+p("本科生毕业设计（论文）开题报告 2")));
    assertEquals(HandbookResult.Overall.INCOMPLETE,result.overall());
    assertTrue(result.materials().stream().allMatch(m->m.recognition()==HandbookResult.Recognition.NOT_FOUND));
    assertTrue(result.materials().stream().allMatch(m->m.problemCount()==null));
  }
  @Test void repeatedActualTitleIsAmbiguousRatherThanPickingFirst() throws Exception {
    var result=new HandbookInspector().inspect(docx(task("A")+task("A")+proposal("A")));
    assertEquals(HandbookResult.Recognition.AMBIGUOUS,result.materials().getFirst().recognition());
    assertEquals(HandbookResult.Overall.INCOMPLETE,result.overall());
  }
  @Test void filledSignaturesRemainPassingWhenASectionIsEmpty() throws Exception {
    var result=new HandbookInspector().inspect(docx(task("A").replace(p("开展系统设计"),"")+proposal("A")));
    assertTrue(result.materials().getFirst().issues().stream().anyMatch(i->i.status()==HandbookResult.RuleStatus.FAIL && i.ruleCode().equals("HB-TASK-02")));
    assertFalse(result.materials().getFirst().issues().stream().anyMatch(i->i.status()==HandbookResult.RuleStatus.FAIL && i.message().contains("签名")));
  }
  @Test void inconsistentTitlesAreExplicitProblems() throws Exception {
    var result=new HandbookInspector().inspect(docx(task("甲系统")+proposal("乙系统")));
    assertEquals(HandbookResult.Overall.HAS_ISSUES,result.overall());
    assertTrue(result.materials().get(1).issues().stream().anyMatch(i->i.ruleCode().equals("HB-CROSS-01") && i.status()==HandbookResult.RuleStatus.FAIL));
  }
  @Test void manualContentsWithoutPageNumbersDoesNotMakeActualMaterialsAmbiguous() throws Exception {
    var result=new HandbookInspector().inspect(docx(p("目录")+p("本科生毕业设计（论文）任务书")+
        p("本科生毕业设计（论文）开题报告")+task("A")+proposal("A")));
    assertTrue(result.materials().stream().allMatch(m->m.recognition()==HandbookResult.Recognition.FOUND));
  }
  @Test void titlesWithoutFormsAreNotSufficientRecognitionEvidence() throws Exception {
    var result=new HandbookInspector().inspect(docx(p("任务书")+p("开题报告")));
    assertEquals(HandbookResult.Overall.INCOMPLETE,result.overall());
    assertTrue(result.materials().stream().allMatch(m->m.recognition()==HandbookResult.Recognition.NOT_FOUND));
  }
  @Test void inlineSectionContentIsAcceptedButNextCellDoesNotFillAnEmptySection() throws Exception {
    String value=task("A").replace(p("一、研究的主要内容")+p("开展系统设计"),p("一、研究的主要内容：开展系统设计"));
    var result=new HandbookInspector().inspect(docx(value+proposal("A")));
    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,0,"HB-TASK-02").status());
    value=task("A").replace(p("四、进度安排")+p("三月至六月"),p("四、进度安排"));
    value=value.replace(cell(p("四、进度安排")),cell(p("四、进度安排"))+cell(p("2026年6月")));
    result=new HandbookInspector().inspect(docx(value+proposal("A")));
    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,0,"HB-TASK-05").status());
  }
  @Test void duplicateTitleFieldsAreReviewAndNeverComparedUsingTheFirstValue() throws Exception {
    String value=task("A").replace(cell(p("论文题目")+p("A")),cell(p("论文题目")+p("A"))+cell(p("论文题目")+p("B")));
    var result=new HandbookInspector().inspect(docx(value+proposal("A")));
    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,0,"HB-TASK-01").status());
    assertTrue(result.materials().get(1).issues().stream().noneMatch(i->i.ruleCode().equals("HB-CROSS-01")));
  }
  @Test void imageOnlyOpinionCannotBeDeclaredEmpty() throws Exception {
    String value=proposal("A").replace(p("同意开题"),"<w:p><w:r><w:drawing/></w:r></w:p>");
    var result=new HandbookInspector().inspect(docx(task("A")+value));
    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"HB-PROP-06").status());
  }
  @Test void movedAwayTextAndUnresolvedAlternateContentCannotProveFilledContent() throws Exception {
    String value=task("A").replace(p("开展系统设计"),"<w:p><w:moveFrom><w:r><w:t>已移走内容</w:t></w:r></w:moveFrom></w:p>");
    var result=new HandbookInspector().inspect(docx(value+proposal("A")));
    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,0,"HB-TASK-02").status());
    value=task("A").replace(p("开展系统设计"),"<w:p><mc:AlternateContent xmlns:mc='http://schemas.openxmlformats.org/markup-compatibility/2006'><mc:Choice Requires='unknown'><w:r><w:t>分支内容</w:t></w:r></mc:Choice><mc:Fallback><w:r><w:t>其他内容</w:t></w:r></mc:Fallback></mc:AlternateContent></w:p>");
    result=new HandbookInspector().inspect(docx(value+proposal("A")));
    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,0,"HB-TASK-02").status());
  }
  @Test void contentControlWrappedMaterialsAreReadWithoutTreatingDeletedHeadingsAsDuplicates() throws Exception {
    var result=new HandbookInspector().inspect(docx("<w:sdt><w:sdtContent>"+task("A")+proposal("A")+"</w:sdtContent></w:sdt>"+
        "<w:moveFrom>"+task("B")+"</w:moveFrom>"));
    assertTrue(result.materials().stream().allMatch(m->m.recognition()==HandbookResult.Recognition.FOUND));
    assertEquals(0,result.problemCount());
  }
  @Test void contentControlWrappedNestedTableIsUnknownRatherThanEmpty() throws Exception {
    String nested="<w:sdt><w:sdtContent><w:tbl>"+cell(p("嵌套内容"))+"</w:tbl></w:sdtContent></w:sdt>";
    String value=task("A").replace(p("开展系统设计"),nested);
    var result=new HandbookInspector().inspect(docx(value+proposal("A")));
    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,0,"HB-TASK-02").status());
  }
  @Test void nestedContentBeforeNextSectionInMergedCellIsReviewRatherThanEmpty() throws Exception {
    String nested="<w:tbl>"+cell(p("嵌套综述内容"))+"</w:tbl>";
    String value=proposal("A").replace(p("综述内容"),nested);

    var result=new HandbookInspector().inspect(docx(task("A")+value));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"HB-PROP-02").status());
    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,1,"HB-PROP-03").status());
    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,1,"HB-PROP-04").status());
    assertEquals(0,result.problemCount());
  }
  @Test void wrappedNestedContentInMiddleOfMergedCellKeepsItsOwnSection() throws Exception {
    String nested="<w:sdt><w:sdtContent><w:tbl>"+cell(p("嵌套技术路线"))+"</w:tbl></w:sdtContent></w:sdt>";
    String value=proposal("A").replace(p("实验方法"),nested);

    var result=new HandbookInspector().inspect(docx(task("A")+value));

    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,1,"HB-PROP-02").status());
    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,1,"HB-PROP-03").status());
    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,1,"HB-PROP-04").status());
    assertEquals(0,result.problemCount());
  }
  @Test void rejectsExcessiveXmlNestingBeforeRecursiveExtraction() throws Exception {
    String wrappers="<w:sdt><w:sdtContent>".repeat(160);
    String endings="</w:sdtContent></w:sdt>".repeat(160);
    Path file=docx(wrappers+task("A")+proposal("A")+endings);
    assertThrows(HandbookDocumentException.class,()->new HandbookInspector().inspect(file));
  }
  @Test void cancellationIsNotWrappedAsAnInvalidDocument() throws Exception {
    Path file=docx(task("A")+proposal("A"));
    Thread.currentThread().interrupt();
    try {
      assertThrows(java.util.concurrent.CancellationException.class,()->new HandbookInspector().inspect(file));
    } finally {Thread.interrupted();}
  }
  @Test void rejectsNonDocxAndExternalEntities() throws Exception {
    Path invalid=directory.resolve("invalid.docx");Files.writeString(invalid,"not a zip");
    assertThrows(HandbookDocumentException.class,()->new HandbookInspector().inspect(invalid));
    Path unsafe=docx(task("A"));
    try(var zip=new ZipOutputStream(Files.newOutputStream(unsafe))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      entry(zip,"word/document.xml","<!DOCTYPE w:document [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>&x;</w:body></w:document>");
    }
    var failure=assertThrows(HandbookDocumentException.class,()->new HandbookInspector().inspect(unsafe));
    assertNotNull(failure.getCause(),"完整包必须真正到达安全XML解析，而不是因缺少关系提前失败");
  }
  static HandbookResult.Issue issue(HandbookResult result,int material,String code) {
    return result.materials().get(material).issues().stream().filter(i->i.ruleCode().equals(code)).findFirst().orElseThrow();
  }
  Path docx(String body) throws Exception {
    return docx(body,defaultStyles());
  }
  Path docx(String body,String styles) throws Exception {
    Path path=Files.createTempFile(directory,"handbook-",".docx");
    try(var zip=new ZipOutputStream(Files.newOutputStream(path))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      entry(zip,"word/document.xml","<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"+body+"</w:body></w:document>");
      if(styles!=null) entry(zip,"word/styles.xml",styles);
    }
    return path;
  }
  Path numberedDocx(String body,String numbering) throws Exception {
    Path path=Files.createTempFile(directory,"handbook-numbered-",".docx");
    try(var zip=new ZipOutputStream(Files.newOutputStream(path))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/><Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      entry(zip,"word/_rels/document.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rIdNum\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" Target=\"numbering.xml\"/></Relationships>");
      entry(zip,"word/document.xml","<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"+body+"</w:body></w:document>");
      entry(zip,"word/styles.xml",defaultStyles());
      entry(zip,"word/numbering.xml",numbering);
    }
    return path;
  }
  static String numberedReference(int numId,String text) {
    return "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\""+numId+"\"/></w:numPr></w:pPr><w:r><w:t>"+text+"</w:t></w:r></w:p>";
  }
  static String proposalWithReferences(String references) {
    return proposal("A").replace(p("三、预期结果")+p("实现系统"),
        p("三、预期结果")+p("实现系统")+p("五、参考文献")+references);
  }
  static String repeatedReferenceErrors() {
    StringBuilder references=new StringBuilder();
    String wrongFont="<w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\"/></w:rPr>";
    for(int number=1;number<=10;number++) {
      String prefix="["+number+"] ";
      String entry="作者. 文献题名[J]. 学术期刊，2024，10(2)："+(number<=2?"6 - 8.":"6-8.");
      if(number<=2) references.append("<w:p><w:r>").append(wrongFont).append("<w:t xml:space=\"preserve\">")
          .append(prefix).append("</w:t></w:r><w:r>").append(wrongFont).append("<w:t>")
          .append(entry).append("</w:t></w:r></w:p>");
      else references.append(p(prefix+entry));
    }
    return references.toString();
  }
  static String decimalNumbering(int start) {return decimalNumberingWithType("singleLevel",start);}
  static String decimalNumberingWithType(String type,int start) {
    return "<w:numbering xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:abstractNum w:abstractNumId=\"0\"><w:multiLevelType w:val=\""+type+"\"/><w:lvl w:ilvl=\"0\"><w:start w:val=\""+start+"\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/><w:suff w:val=\"space\"/></w:lvl></w:abstractNum><w:num w:numId=\"7\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>";
  }
  static String defaultStyles(){return "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults>"+
      "<w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"宋体\"/><w:sz w:val=\"24\"/></w:rPr></w:rPrDefault>"+
      "<w:pPrDefault><w:pPr><w:ind w:firstLine=\"480\"/><w:spacing w:line=\"360\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault>"+
      "</w:docDefaults></w:styles>";}
  static void entry(ZipOutputStream zip,String name,String content) throws IOException {zip.putNextEntry(new ZipEntry(name));zip.write(content.getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
  static String p(String text){return "<w:p><w:r><w:t>"+text+"</w:t></w:r></w:p>";}
  static String cell(String body){return "<w:tr><w:tc>"+body+"</w:tc></w:tr>";}
  static String signature(String signer,String name){return p(signer+"（签名）：")+p(name);}
  static String task(String title){return p("本科生毕业设计（论文）任务书")+"<w:tbl>"+cell(p("论文题目")+p(title))+cell(p("一、研究的主要内容")+p("开展系统设计"))+cell(p("二、涉及的知识和基本要求")+p("掌握数据库"))+cell(p("三、预期目标")+p("完成软件"))+cell(p("四、进度安排")+p("三月至六月"))+cell(signature("学生","张三")+signature("指导教师","李四"))+cell(signature("系主任","王五"))+"</w:tbl>";}
  static String proposal(String title){return p("本科生毕业设计（论文）开题报告")+"<w:tbl>"+cell(p("论文题目")+p(title))+cell(p("一、文献综述")+p("综述内容")+p("二、拟采取的研究方法及技术路线")+p("实验方法")+p("三、预期结果")+p("实现系统"))+cell(signature("学生","张三"))+cell(p("指导教师意见：")+p("同意开题"))+cell(signature("指导教师","李四"))+"</w:tbl>";}
}
