package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookInspectorTest.*;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandbookSectionCoverageTest {
  @TempDir Path directory;
  private static final String METHOD="本课题要研究或解决的问题和拟采用的研究手段（途径）";

  @Test void actualTemplateMethodAndNumberedExpectedResultsAreRecognized() throws Exception {
    var result=inspect(templateProposal());

    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,"HB-PROP-03").status());
    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,"HB-PROP-04").status());
    assertTrue(result.materials().get(1).issues().stream()
        .anyMatch(i->i.ruleCode().contains("HEADING-") && i.location().contains("第 4 行第 1 格，第 2 段")),
        "预期结果的3.1标题必须进入标题格式检查");
  }

  @Test void bothRecoveredSectionsReceiveBodyChecksAndStopBeforeReferences() throws Exception {
    String proposal=templateProposal().replace(p("实验方法"),wrong("采用ESP32开展实验"))
        .replace(p("实现系统"),wrong("完成APP功能"));
    var result=inspect(proposal);
    var failures=result.materials().get(1).issues().stream()
        .filter(i->i.ruleCode().startsWith("HB-PROP-FORMAT-FAIL-")).toList();

    assertEquals(4,failures.size(),"两个段落的字体和行距错误应各自保留独立结果");
    assertEquals(2,failures.stream().map(HandbookResult.Issue::location).distinct().count());
    for(var location:failures.stream().map(HandbookResult.Issue::location).distinct().toList()) {
      var paragraphFailures=failures.stream().filter(failure->failure.location().equals(location)).toList();
      assertEquals(Set.of("正文：中文改为宋体，字母和数字改为 Times New Roman。",
              "正文行距不是 1.5 倍，请调整段落行距。"),
          paragraphFailures.stream().map(HandbookResult.Issue::message).collect(java.util.stream.Collectors.toSet()));
      assertTrue(paragraphFailures.stream().noneMatch(failure->failure.location().contains(" / ")));
    }
    assertFalse(result.materials().get(1).issues().stream().anyMatch(i->i.ruleCode().startsWith("REF-")
        && i.status()!=HandbookResult.RuleStatus.PASS),"参考文献仍只执行参考文献规则");
  }

  @Test void numberedHeadingAloneDoesNotCountAsExpectedResultsContent() throws Exception {
    var result=inspect(templateProposal().replace(p("实现系统"),""));
    var issue=issue(result,"HB-PROP-04");

    assertEquals(HandbookResult.RuleStatus.FAIL,issue.status());
    assertEquals("该小节未填写正文内容",issue.message());
  }

  @Test void numberedInlineAnswerIsCheckedWithoutCheckingItsLabelGlyphs() throws Exception {
    String heading="<w:p><w:r><w:rPr><w:rFonts w:eastAsia=\"Arial\"/></w:rPr>"+
        "<w:t>３．１　预期结果：</w:t></w:r><w:r><w:t>完成系统</w:t></w:r></w:p>";
    var result=inspect(templateProposal().replace(p("3.1 预期结果")+p("实现系统"),heading));

    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,"HB-PROP-04").status());
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(i->i.ruleCode().startsWith("HB-PROP-FORMAT-")),"同段标题字形不应污染答案字体检查");
  }

  @Test void fullwidthNumberedLabelWithExplicitHeadingStyleReceivesHeadingChecks() throws Exception {
    String heading="<w:p><w:pPr><w:pStyle w:val=\"Heading2\"/></w:pPr>"+
        "<w:r><w:rPr><w:rFonts w:eastAsia=\"Arial\"/></w:rPr>"+
        "<w:t>３．１　预期结果：</w:t></w:r><w:r><w:t>完成系统</w:t></w:r></w:p>";
    var result=inspect(templateProposal().replace(p("3.1 预期结果")+p("实现系统"),heading));
    var paragraphIssues=result.materials().get(1).issues().stream()
        .filter(i->i.location().contains("第 4 行第 1 格，第 2 段")).toList();

    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,"HB-PROP-04").status());
    assertTrue(paragraphIssues.stream().anyMatch(i->i.ruleCode().endsWith("HEADING-FONT")
        && i.status()==HandbookResult.RuleStatus.FAIL
        && i.message().equals("二级标题：中文改为黑体，字母和数字改为 Times New Roman。")),
        "共享规则确认的Heading2段落应保留字段标签并检查标题字体");
    assertTrue(paragraphIssues.stream().noneMatch(i->i.ruleCode().startsWith("HB-PROP-FORMAT-FAIL-")
            || i.ruleCode().startsWith("HB-PROP-FORMAT-REVIEW-")),
        "明确的标题段落不应再套用正文格式检查");
  }

  @Test void numberedExpectedResultsHeadingRemainsInTheBodyFormatScope() throws Exception {
    String heading="<w:p><w:pPr><w:spacing w:line=\"460\" w:lineRule=\"exact\"/></w:pPr>"+
        "<w:r><w:rPr><w:rFonts w:eastAsia=\"宋体\" w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>"+
        "<w:sz w:val=\"24\"/></w:rPr><w:t>3.1 预期结果</w:t></w:r></w:p>";
    var result=inspect(templateProposal().replace(p("3.1 预期结果"),heading));
    var headingIssues=result.materials().get(1).issues().stream()
        .filter(i->i.location().contains("正文块 4") && i.location().contains("第 4 行第 1 格，第 2 段")
            && i.ruleCode().contains("HEADING-")).toList();

    assertEquals(HandbookResult.RuleStatus.PASS,issue(result,"HB-PROP-04").status());
    assertTrue(headingIssues.stream().anyMatch(issue->issue.message()
        .equals("二级标题：中文改为黑体，字母和数字改为 Times New Roman。")),
        "numbered section heading must be checked by shared heading rules");
    assertTrue(result.materials().get(1).issues().stream()
        .noneMatch(i->i.location().equals(headingIssues.getFirst().location())
            && i.ruleName().equals("正文段落格式")),"heading must not also receive body-format checks");
  }

  @Test void duplicateCanonicalAndTemplateLabelsRemainAmbiguous() throws Exception {
    var result=inspect(templateProposal().replace(p("二、"+METHOD),
        p("二、"+METHOD)+p("拟采取的研究方法及技术路线")));

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue(result,"HB-PROP-03").status());
  }

  @Test void proseMentionAndUnregisteredSimilarTitleCannotSatisfyARequiredSection() throws Exception {
    var result=inspect(templateProposal().replace(p("二、"+METHOD),p("研究手段的改进设想"))
        .replace(p("三、预期结果和参考文献")+p("3.1 预期结果"),p("本段说明预期结果：后续继续研究")));

    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,"HB-PROP-03").status());
    assertEquals(HandbookResult.RuleStatus.FAIL,issue(result,"HB-PROP-04").status());
  }

  private static HandbookResult.Issue issue(HandbookResult result,String code) {
    return result.materials().get(1).issues().stream().filter(i->i.ruleCode().equals(code)).findFirst().orElseThrow();
  }

  private static String templateProposal() {
    StringBuilder references=new StringBuilder();
    for(int number=1;number<=10;number++) references.append(
        p("["+number+"] 作者. 研究题名[J]. 学术期刊,2024,10(2):6-8.")
            .replace("<w:p>","<w:p><w:pPr><w:ind w:firstLine=\"0\"/></w:pPr>"));
    return p("本科生毕业设计（论文）开题报告")+"<w:tbl>"+
        cell(p("论文题目")+p("A"))+cell(p("一、文献综述")+p("综述内容"))+
        cell(p("二、"+METHOD)+p("实验方法"))+
        cell(p("三、预期结果和参考文献")+p("3.1 预期结果")+p("实现系统")+
            p("3.2 参考文献")+references)+cell(signature("学生","张三"))+
        cell(p("指导教师意见：")+p("同意开题"))+cell(signature("指导教师","李四"))+"</w:tbl>";
  }

  private static String wrong(String text) {
    return "<w:p><w:pPr><w:spacing w:line=\"460\" w:lineRule=\"exact\"/></w:pPr>"+
        "<w:r><w:rPr><w:rFonts w:ascii=\"Calibri\"/></w:rPr><w:t>"+text+"</w:t></w:r></w:p>";
  }

  private HandbookResult inspect(String proposal) throws Exception {
    Path file=Files.createTempFile(directory,"section-coverage-",".docx");
    try(var zip=new ZipOutputStream(Files.newOutputStream(file))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"+
          "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"+
          "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+
          "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      entry(zip,"word/document.xml","<w:document xmlns:w=\""+HandbookDocxReader.W+"\"><w:body>"+
          task("A")+proposal+"</w:body></w:document>");
      entry(zip,"word/styles.xml",defaultStyles());
    }
    return new HandbookInspector().inspect(file);
  }
}
