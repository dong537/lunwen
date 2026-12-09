package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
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
    assertTrue(result.reviewCount()>0,"签名真实性不能自动判为通过");
    assertTrue(result.materials().stream().allMatch(m->m.recognition()==HandbookResult.Recognition.FOUND));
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
            p("学生（签名）：") + "<w:p><w:r><w:drawing/></w:r></w:p>" + p("指导教师（签名）：") + p("系主任（签名）：")) + "</w:tbl>";
    String proposal = p("本科生毕业设计（论文）开题报告") +
        "<w:tbl>" + cell(p("论文题目") + p("A") + p("一、文献综述") + p("综述内容")) + "</w:tbl>" +
        "<w:tbl>" + cell(p("二、拟采取的研究方法及技术路线") + p("实验方法") + p("三、预期结果") + p("实现系统")) + "</w:tbl>" +
        "<w:tbl>" + cell(p("学生（签名）：") + "<w:p><w:r><w:drawing/></w:r></w:p>" +
            p("指导教师意见：") + p("同意开题") + p("指导教师（签名）：")) + "</w:tbl>";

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
  @Test void imageSignaturesAreReviewAndEmptySectionIsFailure() throws Exception {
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
    Path path=Files.createTempFile(directory,"handbook-",".docx");
    try(var zip=new ZipOutputStream(Files.newOutputStream(path))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      entry(zip,"word/document.xml","<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"+body+"</w:body></w:document>");
    }
    return path;
  }
  static void entry(ZipOutputStream zip,String name,String content) throws IOException {zip.putNextEntry(new ZipEntry(name));zip.write(content.getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
  static String p(String text){return "<w:p><w:r><w:t>"+text+"</w:t></w:r></w:p>";}
  static String cell(String body){return "<w:tr><w:tc>"+body+"</w:tc></w:tr>";}
  static String task(String title){return p("本科生毕业设计（论文）任务书")+"<w:tbl>"+cell(p("论文题目")+p(title))+cell(p("一、研究的主要内容")+p("开展系统设计"))+cell(p("二、涉及的知识和基本要求")+p("掌握数据库"))+cell(p("三、预期目标")+p("完成软件"))+cell(p("四、进度安排")+p("三月至六月"))+cell(p("学生（签名）：")+"<w:p><w:r><w:drawing/></w:r></w:p>"+p("指导教师（签名）："))+cell(p("系主任（签名）："))+"</w:tbl>";}
  static String proposal(String title){return p("本科生毕业设计（论文）开题报告")+"<w:tbl>"+cell(p("论文题目")+p(title))+cell(p("一、文献综述")+p("综述内容")+p("二、拟采取的研究方法及技术路线")+p("实验方法")+p("三、预期结果")+p("实现系统"))+cell(p("学生（签名）：")+"<w:p><w:r><w:drawing/></w:r></w:p>")+cell(p("指导教师意见：")+p("同意开题"))+cell(p("指导教师（签名）："))+"</w:tbl>";}
}
