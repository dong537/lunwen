package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.RuleStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandbookSignatureEvidenceTest {
  private static final String IMAGE="<w:r><w:drawing><a:blip r:embed=\"rIdImage\"/></w:drawing></w:r>";
  private static final String EMPTY_OBJECT="<w:p><w:r><w:drawing/></w:r></w:p>";
  @TempDir Path directory;

  @Test void imageInTheLabelParagraphProvesTheFieldIsFilled() throws Exception {
    var issue=taskIssue(row(cell("<w:p><w:r><w:t>学生（签名）：</w:t></w:r>"+IMAGE+"</w:p>")),"STUDENT");
    assertEquals(PASS,issue.status());
    assertTrue(issue.message().contains("图片"));
    assertFalse(issue.message().contains("真实"));
  }
  @Test void imageInTheFollowingParagraphOfTheSameFieldProvesItIsFilled() throws Exception {
    assertEquals(PASS,taskIssue(row(cell(p("学生（签名）：")+"<w:p>"+IMAGE+"</w:p>")),"STUDENT").status());
  }
  @Test void imageInTheImmediateRightHandFieldProvesItIsFilled() throws Exception {
    String signatures=row(cell(p("学生（签名）："))+cell("<w:p>"+IMAGE+"</w:p>")+
        cell(p("指导教师（签名）："))+cell("<w:p>"+IMAGE+"</w:p>"));
    assertEquals(PASS,taskIssue(signatures,"STUDENT").status());
    assertEquals(PASS,taskIssue(signatures,"TEACHER").status());
  }
  @Test void signatureTextCanFillTheLabelParagraphOrItsDedicatedRightHandCell() throws Exception {
    assertEquals(PASS,taskIssue(row(cell(p("学生（签名）：张三"))),"STUDENT").status());
    assertEquals(PASS,taskIssue(row(cell(p("学生（签名）："))+cell(p("张三"))),"STUDENT").status());
  }
  @Test void anEmptySignatureFieldFailsInsteadOfBeingPermanentlyReviewed() throws Exception {
    assertEquals(FAIL,taskIssue(row(cell(p("学生（签名）："))),"STUDENT").status());
  }
  @Test void datesAndPlaceholdersCannotFillASignatureField() throws Exception {
    for(String content:new String[]{"2026年1月31日","日期：2026年1月31日","____","年 月 日"})
      assertEquals(FAIL,taskIssue(row(cell(p("学生（签名）："))+cell(p(content))),"STUDENT").status(),content);
    assertEquals(FAIL,taskIssue(row(cell(p("学生（签名）：2026年1月31日"))),"STUDENT").status());
  }
  @Test void aDateEndsTheDedicatedSignatureAreaBeforeAnyLaterImage() throws Exception {
    assertEquals(FAIL,taskIssue(row(cell(p("学生（签名）：")+p("日期：2026年1月31日")+
        "<w:p>"+IMAGE+"</w:p>")),"STUDENT").status());
  }
  @Test void anotherPersonsImageInTheSameRowCannotFillTheStudentField() throws Exception {
    String signatures=row(cell(p("学生（签名）："))+cell(p(""))+cell(p("指导教师（签名）："))+
        cell("<w:p>"+IMAGE+"</w:p>"));
    assertEquals(FAIL,taskIssue(signatures,"STUDENT").status());
    assertEquals(PASS,taskIssue(signatures,"TEACHER").status());
  }
  @Test void aSecondAdvisorsImageInTheSameCellCannotFillTheFirstAdvisorField() throws Exception {
    String signatures=row(cell(p("指导教师（签名）：")+
        "<w:p><w:r><w:t>第二导师（签名）：</w:t></w:r>"+IMAGE+"</w:p>"+p("2026年3月13日")));
    assertEquals(FAIL,taskIssue(signatures,"TEACHER").status());
  }
  @Test void aLaterRowsImageCannotFillAnEmptyField() throws Exception {
    assertEquals(FAIL,taskIssue(row(cell(p("学生（签名）：")))+
        row(cell("<w:p>"+IMAGE+"</w:p>")),"STUDENT").status());
  }
  @Test void missingFieldDoesNotBorrowTheProposalSignature() throws Exception {
    assertEquals(FAIL,taskIssue(row(cell(p("指导教师（签名）：李四"))),"STUDENT").status());
  }
  @Test void repeatedLabelsAreAmbiguousEvenWhenBothHaveText() throws Exception {
    assertEquals(REVIEW,taskIssue(row(cell(p("学生（签名）：张三")))+
        row(cell(p("学生（签名）：李四"))),"STUDENT").status());
  }
  @Test void anImageSharedByTwoLabelsInOneParagraphCannotBeAssignedToEitherPerson() throws Exception {
    String signatures=row(cell("<w:p><w:r><w:t>学生（签名）： 指导教师（签名）：</w:t></w:r>"+IMAGE+"</w:p>"));
    assertEquals(REVIEW,taskIssue(signatures,"STUDENT").status());
    assertEquals(REVIEW,taskIssue(signatures,"TEACHER").status());
  }
  @Test void anUnresolvedObjectDoesNotProveTheFieldIsFilledOrEmpty() throws Exception {
    assertEquals(REVIEW,taskIssue(row(cell(p("学生（签名）：")+EMPTY_OBJECT)),"STUDENT").status());
    assertEquals(REVIEW,taskIssue(row(cell(p("学生（签名）：")+
        "<mc:AlternateContent><mc:Choice Requires=\"w\"><w:p>"+IMAGE+"</w:p></mc:Choice></mc:AlternateContent>")),"STUDENT").status());
  }
  @Test void missingOrExternalImageRelationshipDoesNotCountAsEmbeddedSignature() throws Exception {
    String signatures=row(cell("<w:p><w:r><w:t>学生（签名）：</w:t></w:r>"+IMAGE+"</w:p>"));
    for(String relation:new String[]{"", "<Relationship Id=\"rIdImage\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"https://example.invalid/signature.png\" TargetMode=\"External\"/>"}) {
      var result=new HandbookInspector().inspect(docx(signatures,relation));
      assertEquals(REVIEW,issue(result,"STUDENT").status());
    }
  }

  private HandbookResult.Issue taskIssue(String signatures,String signer) throws Exception {
    return issue(new HandbookInspector().inspect(docx(signatures,
        "<Relationship Id=\"rIdImage\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/signature.png\"/>")),signer);
  }
  private static HandbookResult.Issue issue(HandbookResult result,String signer) {
    return result.materials().getFirst().issues().stream()
        .filter(value->value.ruleCode().equals("HB-TASK-SIGN-"+signer)).findFirst().orElseThrow();
  }
  private Path docx(String signatures,String imageRelationship) throws Exception {
    String task=p("本科生毕业设计（论文）任务书")+"<w:tbl>"+
        row(cell(p("论文题目：系统设计")))+row(cell(p("一、研究的主要内容：开展研究")))+
        row(cell(p("二、涉及的知识和基本要求：掌握技术")))+row(cell(p("三、预期目标：完成系统")))+
        row(cell(p("四、进度安排：按期完成")))+signatures+"</w:tbl>";
    String proposal=p("本科生毕业设计（论文）开题报告")+"<w:tbl>"+
        row(cell(p("论文题目：系统设计")))+row(cell(p("一、文献综述：文献研究")+
        p("二、拟采取的研究方法及技术路线：实验研究")+p("三、预期结果：实现系统")))+
        row(cell(p("学生（签名）：王五")))+row(cell(p("指导教师意见：同意开题")))+
        row(cell(p("指导教师（签名）：李四")))+"</w:tbl>";
    Path path=Files.createTempFile(directory,"handbook-signature-",".docx");
    try(var zip=new ZipOutputStream(Files.newOutputStream(path))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"png\" ContentType=\"image/png\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      entry(zip,"word/_rels/document.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+imageRelationship+"</Relationships>");
      entry(zip,"word/document.xml","<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"><w:body>"+task+proposal+"</w:body></w:document>");
      zip.putNextEntry(new ZipEntry("word/media/signature.png"));
      zip.write(Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jc1cAAAAASUVORK5CYII="));
      zip.closeEntry();
    }
    return path;
  }
  private static String p(String text) {return "<w:p><w:r><w:t>"+text+"</w:t></w:r></w:p>";}
  private static String cell(String body) {return "<w:tc>"+body+"</w:tc>";}
  private static String row(String cells) {return "<w:tr>"+cells+"</w:tr>";}
  private static void entry(ZipOutputStream zip,String name,String content) throws IOException {
    zip.putNextEntry(new ZipEntry(name));zip.write(content.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
  }
}
