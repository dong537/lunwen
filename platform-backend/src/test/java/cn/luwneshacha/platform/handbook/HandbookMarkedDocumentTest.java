package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.*;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.transform.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.*;

class HandbookMarkedDocumentTest {
  private static final String W=HandbookDocxReader.W;
  private static final String CT="http://schemas.openxmlformats.org/package/2006/content-types";
  private static final String R="http://schemas.openxmlformats.org/package/2006/relationships";

  @TempDir Path temp;

  @Test void generatedFilePreservesTextCommentsOnlyFailuresAndUsesDocumentLevelAnchorWhenUnresolved() throws Exception {
    Path source=source();
    String targetLocation=new HandbookDocxReader().read(source).stream().filter(HandbookDocxReader.Block::table)
        .flatMap(block->block.lines().stream()).filter(line->line.text().equals("定位目标段落"))
        .map(HandbookDocxReader.Line::location).findFirst().orElseThrow();
    Path marked=temp.resolve("marked.docx");

    new HandbookMarkedDocument().generate(source,marked,result(
        issue("HB-TASK-01","论文题目",RuleStatus.FAIL,"题目不能为空",targetLocation),
        issue("HB-PROP-SIGN","学生签名",RuleStatus.REVIEW,"需要人工核验签名","开题报告 / 学生签名"),
        issue("HB-TASK-02","已填写",RuleStatus.PASS,"已填写",targetLocation),
        issue("HB-TASK-03","不适用",RuleStatus.NOT_APPLICABLE,"不适用",targetLocation)));

    try(XWPFDocument document=new XWPFDocument(Files.newInputStream(marked))) {
      assertTrue(document.getParagraphs().stream().anyMatch(p->p.getText().contains("原文段落")));
      assertTrue(document.getTables().stream().flatMap(t->t.getRows().stream())
          .flatMap(row->row.getTableCells().stream()).flatMap(cell->cell.getParagraphs().stream())
          .anyMatch(p->p.getText().contains("定位目标段落")));
    }
    var entries=entries(marked);
    assertTrue(entries.containsKey("word/comments.xml"));
    Document output=parseXml(entries.get("word/document.xml"));
    var comments=output.getElementsByTagNameNS(W,"commentRangeStart");
    assertEquals(1,comments.getLength());
    boolean targetParagraphAnchored=false;
    boolean documentLevelAnchor=false;
    int emptyAnchors=0;
    var paragraphs=output.getElementsByTagNameNS(W,"p");
    for(int i=0;i<paragraphs.getLength();i++) {
      Element paragraph=(Element)paragraphs.item(i);
      if(paragraph.getElementsByTagNameNS(W,"commentRangeStart").getLength()>0) {
        if(paragraph.getTextContent().contains("定位目标段落")) targetParagraphAnchored=true;
        else if(paragraph.getTextContent().contains("文档级批注（未能精确定位到原文段落）")) documentLevelAnchor=true;
        else if(paragraph.getTextContent().isBlank()) emptyAnchors++;
      }
    }
    assertTrue(targetParagraphAnchored,"comment range belongs to "+targetLocation);
    assertFalse(documentLevelAnchor,"a REVIEW issue must not add a comment");
    assertEquals(0,emptyAnchors,"document-level comments must not use empty anchors");
    var commentPart=parseXml(entries.get("word/comments.xml"));
    assertEquals(1,commentPart.getElementsByTagNameNS(W,"comment").getLength());
    String commentText=commentPart.getDocumentElement().getTextContent();
    assertTrue(commentText.contains("题目不能为空"));
    assertFalse(commentText.contains("开题报告 / 学生签名"));
    assertFalse(commentText.contains("文档级批注：未能精确定位到原文段落"));
    assertFalse(commentText.contains("已填写"));
    assertFalse(commentText.contains("不适用"));
    assertTrue(containsRelationship(entries.get("word/_rels/document.xml.rels"),"comments"));
    assertTrue(containsContentType(entries.get("[Content_Types].xml"),"/word/comments.xml"));
  }

  @Test void resolvesSemanticMaterialFieldToItsSourceParagraph() throws Exception {
    Path source=sourceWithTaskTitleField();
    Path marked=temp.resolve("marked-semantic.docx");

    new HandbookMarkedDocument().generate(source,marked,result(
        issue("HB-TASK-01","论文题目",RuleStatus.FAIL,"论文题目不能为空","任务书 / 论文题目")));

    Document output=parseXml(entries(marked).get("word/document.xml"));
    var starts=output.getElementsByTagNameNS(W,"commentRangeStart");
    assertEquals(1,starts.getLength());
    String anchorText=((Element)starts.item(0)).getParentNode().getTextContent();
    assertTrue(anchorText.contains("论文题目"),"semantic comment should be attached to its source field");
    assertFalse(anchorText.contains("文档标题"),"semantic comment must not fall back to the document title");
    String commentText=parseXml(entries(marked).get("word/comments.xml")).getDocumentElement().getTextContent();
    assertFalse(commentText.contains("文档级批注"));
  }

  @Test void inspectorFormattingFailureIsAnnotatedOnItsOriginalBodyParagraph() throws Exception {
    String targetText="开展系统设计（验证）";
    String wrongFont="<w:p><w:r><w:rPr><w:rFonts w:eastAsia=\"Times New Roman\"/></w:rPr>"+
        "<w:t>开展系统设计（验证）</w:t></w:r></w:p>";
    String task=HandbookInspectorTest.task("示例论文")
        .replace(HandbookInspectorTest.p("开展系统设计"),wrongFont);
    Path source=sourceWithHandbook(task+HandbookInspectorTest.proposal("示例论文"));
    HandbookResult inspected=new HandbookInspector().inspect(source);
    Issue failure=inspected.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")).findFirst().orElseThrow();
    assertEquals("正文：中文改为宋体，字母和数字改为 Times New Roman。",failure.message());
    String expectedLocation=new HandbookDocxReader().read(source).stream()
        .flatMap(block->block.lines().stream()).filter(line->line.text().equals(targetText))
        .map(HandbookDocxReader.Line::location).findFirst().orElseThrow();
    assertEquals(expectedLocation,failure.location());

    Path marked=temp.resolve("marked-body-format.docx");
    new HandbookMarkedDocument().generate(source,marked,inspected);

    Map<String,byte[]> parts=entries(marked);
    Document document=parseXml(parts.get("word/document.xml"));
    NodeList starts=document.getElementsByTagNameNS(W,"commentRangeStart");
    assertEquals(1,starts.getLength());
    Node paragraph=starts.item(0).getParentNode();
    assertTrue(paragraph.getTextContent().contains(targetText),
        "the comment range must be anchored to the body paragraph reported by the inspector");
    assertFalse(paragraph.getTextContent().contains("文档级批注"));

    Document comments=parseXml(parts.get("word/comments.xml"));
    assertEquals(1,comments.getElementsByTagNameNS(W,"comment").getLength());
    assertEquals(failure.message(),comments.getDocumentElement().getTextContent(),
        "body format annotations reuse thesis comment text without a handbook wrapper");
  }

  @Test void inspectorMultipleBodyFailuresCreateIndependentCommentsAtTheSameParagraph() throws Exception {
    String targetText="开展系统设计 A1";
    String wrong="<w:p><w:pPr><w:ind w:firstLine=\"0\"/><w:spacing w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>"+
        "<w:r><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:eastAsia=\"仿宋\"/><w:sz w:val=\"20\"/></w:rPr>"+
        "<w:t>"+targetText+"</w:t></w:r></w:p>";
    Path source=sourceWithHandbook(HandbookInspectorTest.task("示例论文")
        .replace(HandbookInspectorTest.p("开展系统设计"),wrong)+HandbookInspectorTest.proposal("示例论文"));
    HandbookResult inspected=new HandbookInspector().inspect(source);
    List<Issue> failures=inspected.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")).toList();
    assertEquals(4,failures.size());
    Path marked=temp.resolve("marked-multiple-body-errors.docx");

    new HandbookMarkedDocument().generate(source,marked,inspected);

    Map<String,byte[]> parts=entries(marked);
    Document document=parseXml(parts.get("word/document.xml"));
    Document comments=parseXml(parts.get("word/comments.xml"));
    NodeList commentNodes=comments.getElementsByTagNameNS(W,"comment");
    assertEquals(4,commentNodes.getLength(),"行距、缩进、字体和字号必须各写一条 Word 批注");
    Set<String> messages=new HashSet<>();
    for(int index=0;index<commentNodes.getLength();index++) {
      Element comment=(Element)commentNodes.item(index);
      String id=comment.getAttributeNS(W,"id");
      messages.add(comment.getTextContent());
      for(String marker:List.of("commentRangeStart","commentRangeEnd","commentReference")) {
        NodeList markers=document.getElementsByTagNameNS(W,marker);
        List<Element> matches=new ArrayList<>();
        for(int i=0;i<markers.getLength();i++) {
          Element node=(Element)markers.item(i);
          if(id.equals(node.getAttributeNS(W,"id"))) matches.add(node);
        }
        assertEquals(1,matches.size(),marker+" must occur once for comment "+id);
        Node anchor=matches.getFirst();
        while(anchor!=null && !(anchor instanceof Element e && W.equals(e.getNamespaceURI()) && "p".equals(e.getLocalName())))
          anchor=anchor.getParentNode();
        assertNotNull(anchor);
        assertEquals(targetText,anchor.getTextContent(),"every comment must remain on the exact original paragraph");
      }
    }
    assertEquals(failures.stream().map(Issue::message).collect(java.util.stream.Collectors.toSet()),messages);
    assertTrue(messages.contains("正文行距不是 1.5 倍，请调整段落行距。"));
    assertTrue(messages.stream().anyMatch(message->message.contains("首行缩进")));
    assertFalse(messages.stream().anyMatch(message->message.contains("\n") || message.contains("[未通过]")));
  }

  @Test void inspectorHeadingFailureKeepsThesisCommentTextOnItsOriginalParagraph() throws Exception {
    String heading="第1章系统设计";
    String malformedHeading="<w:p><w:pPr><w:jc w:val=\"left\"/></w:pPr><w:r><w:rPr>"+
        "<w:rFonts w:eastAsia=\"宋体\" w:ascii=\"Arial\" w:hAnsi=\"Arial\"/><w:sz w:val=\"24\"/>"+
        "</w:rPr><w:t>"+heading+"</w:t></w:r></w:p>";
    String task=HandbookInspectorTest.task("示例论文")
        .replace(HandbookInspectorTest.p("开展系统设计"),malformedHeading);
    Path source=sourceWithHandbook(task+HandbookInspectorTest.proposal("示例论文"));
    HandbookResult inspected=new HandbookInspector().inspect(source);
    List<Issue> failures=inspected.materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().contains("HEADING-FAIL-")).toList();
    assertEquals(4,failures.size());
    Path marked=temp.resolve("marked-heading-format.docx");

    new HandbookMarkedDocument().generate(source,marked,inspected);

    Map<String,byte[]> parts=entries(marked);
    Document document=parseXml(parts.get("word/document.xml"));
    NodeList starts=document.getElementsByTagNameNS(W,"commentRangeStart");
    assertEquals(4,starts.getLength());
    for(int index=0;index<starts.getLength();index++)
      assertEquals(heading,starts.item(index).getParentNode().getTextContent(),
          "every comment range must stay on the heading paragraph");
    Document comments=parseXml(parts.get("word/comments.xml"));
    NodeList nodes=comments.getElementsByTagNameNS(W,"comment");
    assertEquals(4,nodes.getLength());
    Set<String> messages=new HashSet<>();
    for(int index=0;index<nodes.getLength();index++) messages.add(nodes.item(index).getTextContent());
    assertEquals(failures.stream().map(Issue::message).collect(java.util.stream.Collectors.toSet()),messages,
        "each heading annotation reuses its own thesis Word comment without a handbook wrapper");
    assertTrue(comments.getDocumentElement().getTextContent().contains("编号和标题直接连在一起，需要留 2 格。请在编号后输入 2 个普通空格，再写标题。"));
  }

  @Test void createsOneDistinctCommentForEachFailingIssue() throws Exception {
    Path source=source();
    List<HandbookDocxReader.Line> lines=new HandbookDocxReader().read(source).stream()
        .flatMap(block->block.lines().stream()).toList();
    Path marked=temp.resolve("marked-multiple-failures.docx");

    new HandbookMarkedDocument().generate(source,marked,result(
        issue("HB-TASK-01","论文题目",RuleStatus.FAIL,"题目不能为空",lines.get(0).location()),
        issue("HB-TASK-02","正文内容",RuleStatus.FAIL,"正文不能为空",lines.get(1).location())));

    Document document=parseXml(entries(marked).get("word/document.xml"));
    Document comments=parseXml(entries(marked).get("word/comments.xml"));
    assertEquals(2,comments.getElementsByTagNameNS(W,"comment").getLength(),
        "each FAIL must produce one new comment when the source has no old comments");
    assertEquals(2,document.getElementsByTagNameNS(W,"commentRangeStart").getLength());
    Set<String> commentIds=new HashSet<>();
    for(int i=0;i<comments.getElementsByTagNameNS(W,"comment").getLength();i++)
      commentIds.add(((Element)comments.getElementsByTagNameNS(W,"comment").item(i)).getAttributeNS(W,"id"));
    for(String marker:List.of("commentRangeStart","commentRangeEnd","commentReference")) {
      NodeList nodes=document.getElementsByTagNameNS(W,marker);
      assertEquals(2,nodes.getLength(),"each comment must have a "+marker);
      for(int i=0;i<nodes.getLength();i++)
        assertTrue(commentIds.contains(((Element)nodes.item(i)).getAttributeNS(W,"id")),
            marker+" must reference a generated comment");
    }
    assertTrue(comments.getDocumentElement().getTextContent().contains("题目不能为空"));
    assertTrue(comments.getDocumentElement().getTextContent().contains("正文不能为空"));
  }

  @Test void repeatedReferenceErrorsAreAnnotatedOnEachOriginalReferenceParagraph() throws Exception {
    Path source=sourceWithHandbook(HandbookInspectorTest.task("A")+
        HandbookInspectorTest.proposalWithReferences(HandbookInspectorTest.repeatedReferenceErrors()));
    HandbookResult inspected=new HandbookInspector().inspect(source);
    List<Issue> failures=inspected.materials().get(1).issues().stream()
        .filter(issue->issue.status()==RuleStatus.FAIL).toList();
    Map<String,String> locationByText=new HashMap<>();
    new HandbookDocxReader().read(source).stream().flatMap(block->block.lines().stream())
        .filter(line->line.text().startsWith("[1] ") || line.text().startsWith("[2] "))
        .forEach(line->locationByText.put(line.text(),line.location()));
    Path marked=temp.resolve("marked-reference-errors.docx");

    new HandbookMarkedDocument().generate(source,marked,inspected);

    Map<String,byte[]> parts=entries(marked);
    Document document=parseXml(parts.get("word/document.xml"));
    Document comments=parseXml(parts.get("word/comments.xml"));
    NodeList starts=document.getElementsByTagNameNS(W,"commentRangeStart");
    NodeList commentNodes=comments.getElementsByTagNameNS(W,"comment");
    assertEquals(4,starts.getLength(),"each bad reference needs both original thesis rule comments");
    assertEquals(failures.size(),commentNodes.getLength());
    Map<String,String> commentById=new HashMap<>();
    for(int index=0;index<commentNodes.getLength();index++) {
      Element comment=(Element)commentNodes.item(index);
      commentById.put(comment.getAttributeNS(W,"id"),comment.getTextContent());
    }
    Map<String,Integer> anchorsPerParagraph=new HashMap<>();
    for(int index=0;index<starts.getLength();index++) {
      Element start=(Element)starts.item(index);
      String paragraphText=start.getParentNode().getTextContent();
      assertTrue(locationByText.containsKey(paragraphText),"unexpected annotation anchor: "+paragraphText);
      String message=commentById.get(start.getAttributeNS(W,"id"));
      assertTrue(failures.stream().anyMatch(issue->issue.location().equals(locationByText.get(paragraphText)) &&
          issue.message().equals(message)),"reference comments must retain their issue's thesis text and location");
      anchorsPerParagraph.merge(paragraphText,1,Integer::sum);
    }
    assertEquals(locationByText.keySet(),anchorsPerParagraph.keySet());
    assertTrue(anchorsPerParagraph.values().stream().allMatch(count->count==2));
    assertFalse(document.getDocumentElement().getTextContent().contains("文档级批注"));
    assertFalse(comments.getDocumentElement().getTextContent().contains("文档级批注"));
  }

  @Test void automaticNumberingPolicyCreatesOneThesisCommentPerBodyAndReferenceParagraph() throws Exception {
    String task=HandbookInspectorTest.task("A").replace(HandbookInspectorTest.p("开展系统设计"),
        HandbookInspectorTest.numberedReference(7,"补充说明，普通正文内容。"));
    String proposal=HandbookInspectorTest.proposalWithReferences(
        HandbookInspectorTest.numberedReference(8,"作者甲. 文献题名[J]. 学术期刊，2024，10(2)：6-8.")+
        HandbookInspectorTest.numberedReference(8,"作者乙. 另一题名[J]. 学术期刊，2024，10(3)：9-12."));
    String numbering=HandbookInspectorTest.decimalNumbering(1).replace("</w:numbering>",
        "<w:num w:numId=\"8\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>");
    Path source=sourceWithNumberedHandbook(task+proposal,numbering);
    HandbookResult inspected=new HandbookInspector().inspect(source);
    List<Issue> allFailures=inspected.materials().stream().flatMap(material->material.issues().stream())
        .filter(issue->issue.status()==RuleStatus.FAIL).toList();
    List<Issue> failures=allFailures.stream()
        .filter(issue->issue.status()==RuleStatus.FAIL&&issue.ruleCode().contains("NUMBERING-01")).toList();
    Map<String,String> locationByText=new HashMap<>();
    new HandbookDocxReader().read(source).stream().flatMap(block->block.lines().stream())
        .filter(line->line.text().startsWith("补充说明")||line.text().startsWith("作者甲.")||line.text().startsWith("作者乙."))
        .forEach(line->locationByText.put(line.text(),line.location()));
    Path marked=temp.resolve("marked-automatic-numbering.docx");

    new HandbookMarkedDocument().generate(source,marked,inspected);

    Map<String,byte[]> parts=entries(marked);
    Document document=parseXml(parts.get("word/document.xml"));
    Document comments=parseXml(parts.get("word/comments.xml"));
    NodeList starts=document.getElementsByTagNameNS(W,"commentRangeStart");
    NodeList commentNodes=comments.getElementsByTagNameNS(W,"comment");
    assertEquals(3,failures.size(),"正文列表和两条文献的自动编号都必须单独失败: "+failures);
    assertEquals(allFailures.size(),starts.getLength());
    assertEquals(allFailures.size(),commentNodes.getLength(),"每个 FAIL 产生一条真实 Word 批注");
    Map<String,String> commentById=new HashMap<>();
    for(int i=0;i<commentNodes.getLength();i++) {
      Element comment=(Element)commentNodes.item(i);
      commentById.put(comment.getAttributeNS(W,"id"),comment.getTextContent());
    }
    Set<String> annotatedLocations=new HashSet<>();
    for(int i=0;i<starts.getLength();i++) {
      Element start=(Element)starts.item(i);
      String text=start.getParentNode().getTextContent();
      String location=locationByText.get(text);
      String comment=commentById.get(start.getAttributeNS(W,"id"));
      boolean numberingComment=failures.stream().anyMatch(issue->issue.message().equals(comment));
      if(!numberingComment) continue;
      assertNotNull(location,"unexpected automatic-numbering anchor: "+text);
      assertTrue(failures.stream().anyMatch(issue->issue.location().equals(location)&&issue.message().equals(comment)),
          "numbering comment must point to its exact source paragraph");
      assertTrue(annotatedLocations.add(location),"a source paragraph must receive one numbering comment");
    }
    assertEquals(new HashSet<>(locationByText.values()),annotatedLocations);
  }

  @Test void unresolvedReferenceFailureRetainsTheDocumentLevelExplanation() throws Exception {
    Path marked=temp.resolve("marked-unresolved-reference.docx");
    new HandbookMarkedDocument().generate(source(),marked,result(
        issue("REF-FONT-0002","参考文献字体",RuleStatus.FAIL,
            "参考文献：中文改为宋体，字母和数字改为 Times New Roman。","无法映射的参考文献段落")));

    Map<String,byte[]> parts=entries(marked);
    String commentText=parseXml(parts.get("word/comments.xml")).getDocumentElement().getTextContent();
    assertTrue(commentText.contains("参考文献：中文改为宋体"));
    assertTrue(commentText.contains("文档级批注：未能精确定位到原文段落"));
  }

  @Test void avoidsIdsLeftByCommentMarkersInTheOriginalDocument() throws Exception {
    Path source=withExistingCommentAndRange(source());
    Path marked=temp.resolve("marked-stale-range.docx");

    new HandbookMarkedDocument().generate(source,marked,result(
        issue("HB-TASK-01","论文题目",RuleStatus.FAIL,"无法定位题目","不存在的语义锚点")));

    Document document=parseXml(entries(marked).get("word/document.xml"));
    Document comments=parseXml(entries(marked).get("word/comments.xml"));
    Set<String> commentIds=new HashSet<>();
    NodeList commentNodes=comments.getElementsByTagNameNS(W,"comment");
    for(int i=0;i<commentNodes.getLength();i++)
      commentIds.add(((Element)commentNodes.item(i)).getAttributeNS(W,"id"));
    assertTrue(commentIds.contains("4"),"the existing comment must be preserved");
    assertTrue(commentIds.contains("11"),"the generated id must be above stale range id 10");
    assertEquals(2,document.getElementsByTagNameNS(W,"commentRangeStart").getLength());
    NodeList starts=document.getElementsByTagNameNS(W,"commentRangeStart");
    Set<String> startIds=new HashSet<>();
    for(int i=0;i<starts.getLength();i++) startIds.add(((Element)starts.item(i)).getAttributeNS(W,"id"));
    assertTrue(startIds.contains("10"),"the stale original range must remain intact");
    assertTrue(startIds.contains("11"),"the generated range must use a fresh id");
  }

  @Test void reviewOnlyResultDoesNotAddComments() throws Exception {
    Path source=source();
    Path marked=temp.resolve("marked-review-only.docx");

    new HandbookMarkedDocument().generate(source,marked,result(
        issue("HB-PROP-SIGN","学生签名",RuleStatus.REVIEW,"需要人工核验签名","开题报告 / 学生签名")));

    Map<String,byte[]> before=entries(source);
    Map<String,byte[]> after=entries(marked);
    assertEquals(before.keySet(),after.keySet());
    for(String name:before.keySet()) assertArrayEquals(before.get(name),after.get(name),"part changed: "+name);
    assertFalse(after.containsKey("word/comments.xml"));
  }

  @Test void keepsExistingCommentAndUnrelatedPartsByteForByte() throws Exception {
    Path source=withExistingComment(source());
    Map<String,byte[]> before=entries(source);
    Path marked=temp.resolve("marked-existing.docx");

    new HandbookMarkedDocument().generate(source,marked,result(
        issue("HB-TASK-01","论文题目",RuleStatus.FAIL,"题目不能为空","不存在的语义锚点")));

    Map<String,byte[]> after=entries(marked);
    for(String name:before.keySet()) {
      if(Set.of("word/document.xml","word/comments.xml","word/_rels/document.xml.rels","[Content_Types].xml").contains(name)) continue;
      assertArrayEquals(before.get(name),after.get(name),"unrelated package part changed: "+name);
    }
    String comments=parseXml(after.get("word/comments.xml")).getDocumentElement().getTextContent();
    assertTrue(comments.contains("保留原有批注"));
    assertTrue(comments.contains("题目不能为空"));
    Document doc=parseXml(after.get("word/document.xml"));
    var starts=doc.getElementsByTagNameNS(W,"commentRangeStart");
    assertEquals(1,starts.getLength());
    String anchorText=((Element)starts.item(0)).getParentNode().getTextContent();
    assertEquals("\u200B",anchorText,"document-level comments must not highlight unrelated source text");
    assertTrue(comments.contains("文档级批注：未能精确定位到原文段落"));
  }

  @Test void rewritesStoredPackagePartsWithoutReusingTheirOldCrcOrSize() throws Exception {
    Path source=storedPackage(source());
    Path marked=temp.resolve("marked-stored.docx");

    new HandbookMarkedDocument().generate(source,marked,result(
        issue("HB-TASK-01","论文题目",RuleStatus.FAIL,"题目不能为空","正文块 1")));

    try(XWPFDocument document=new XWPFDocument(Files.newInputStream(marked))) {
      assertTrue(document.getParagraphs().stream().anyMatch(p->p.getText().contains("原文段落")));
    }
    assertTrue(parseXml(entries(marked).get("word/comments.xml"))
        .getDocumentElement().getTextContent().contains("题目不能为空"));
  }

  @Test void rejectsMalformedOrUnsafeDocxWithoutProducingOutput() throws Exception {
    Path source=temp.resolve("unsafe.docx");
    try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(source))) {
      entry(zip,"word/document.xml","<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///etc/passwd'>]><x>&e;</x>");
    }
    Path marked=temp.resolve("unsafe-marked.docx");
    assertThrows(HandbookDocumentException.class,()->new HandbookMarkedDocument().generate(source,marked,
        result(issue("HB-1","规则",RuleStatus.FAIL,"问题","位置"))));
    assertFalse(Files.exists(marked));
  }

  private Path source() throws IOException {
    Path path=temp.resolve("source-"+UUID.randomUUID()+".docx");
    try(XWPFDocument document=new XWPFDocument();OutputStream out=Files.newOutputStream(path)) {
      document.createParagraph().createRun().setText("原文段落");
      XWPFTable table=document.createTable(1,1);
      table.getRow(0).getCell(0).getParagraphs().getFirst().createRun().setText("定位目标段落");
      document.write(out);
    }
    return path;
  }

  private Path sourceWithTaskTitleField() throws IOException {
    Path path=temp.resolve("semantic-source-"+UUID.randomUUID()+".docx");
    try(XWPFDocument document=new XWPFDocument();OutputStream out=Files.newOutputStream(path)) {
      document.createParagraph().createRun().setText("文档标题");
      document.createParagraph().createRun().setText("任务书");
      XWPFTable table=document.createTable(1,2);
      table.getRow(0).getCell(0).getParagraphs().getFirst().createRun().setText("论文题目");
      table.getRow(0).getCell(1).getParagraphs().getFirst().createRun().setText("示例论文");
      document.createParagraph().createRun().setText("开题报告");
      document.write(out);
    }
    return path;
  }

  private Path sourceWithHandbook(String body) throws IOException {
    return sourceWithHandbook(body,null);
  }

  private Path sourceWithNumberedHandbook(String body,String numbering) throws IOException {
    return sourceWithHandbook(body,numbering);
  }

  private Path sourceWithHandbook(String body,String numbering) throws IOException {
    Path path=temp.resolve("handbook-format-source-"+UUID.randomUUID()+".docx");
    String contentTypes="<Types xmlns=\""+CT+"\"><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"+
        "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"+
        (numbering==null?"":"<Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>")+"</Types>";
    String relationships="<Relationships xmlns=\""+R+"\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>";
    String documentRelationships="<Relationships xmlns=\""+R+"\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"+
        (numbering==null?"":"<Relationship Id=\"rIdNum\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" Target=\"numbering.xml\"/>")+"</Relationships>";
    String document="<w:document xmlns:w=\""+W+"\"><w:body>"+body+"</w:body></w:document>";
    try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(path))) {
      entry(zip,"[Content_Types].xml",contentTypes);
      entry(zip,"_rels/.rels",relationships);
      entry(zip,"word/document.xml",document);
      entry(zip,"word/_rels/document.xml.rels",documentRelationships);
      entry(zip,"word/styles.xml",HandbookInspectorTest.defaultStyles());
      if(numbering!=null) entry(zip,"word/numbering.xml",numbering);
    }
    return path;
  }

  private Path storedPackage(Path original) throws IOException {
    Path path=temp.resolve("stored-"+UUID.randomUUID()+".docx");
    try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(path))) {
      for(var entry:entries(original).entrySet()) {
        CRC32 crc=new CRC32();crc.update(entry.getValue());
        ZipEntry stored=new ZipEntry(entry.getKey());
        stored.setMethod(ZipEntry.STORED);stored.setSize(entry.getValue().length);
        stored.setCompressedSize(entry.getValue().length);stored.setCrc(crc.getValue());
        zip.putNextEntry(stored);zip.write(entry.getValue());zip.closeEntry();
      }
    }
    return path;
  }

  private Path withExistingComment(Path source) throws Exception {
    Path path=temp.resolve("source-existing-"+UUID.randomUUID()+".docx");
    Map<String,byte[]> entries=entries(source);
    String comments="<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:comments xmlns:w=\""+W+"\"><w:comment w:id=\"4\" w:author=\"teacher\"><w:p><w:r><w:t>保留原有批注</w:t></w:r></w:p></w:comment></w:comments>";
    entries.put("word/comments.xml",comments.getBytes(StandardCharsets.UTF_8));
    String rels=new String(entries.get("word/_rels/document.xml.rels"),StandardCharsets.UTF_8)
        .replace("</Relationships>","<Relationship Id=\"rIdExistingComments\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments\" Target=\"comments.xml\"/></Relationships>");
    entries.put("word/_rels/document.xml.rels",rels.getBytes(StandardCharsets.UTF_8));
    String types=new String(entries.get("[Content_Types].xml"),StandardCharsets.UTF_8)
        .replace("</Types>","<Override PartName=\"/word/comments.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml\"/></Types>");
    entries.put("[Content_Types].xml",types.getBytes(StandardCharsets.UTF_8));
    writeEntries(path,entries);
    return path;
  }

  private Path withExistingCommentAndRange(Path source) throws Exception {
    Path path=withExistingComment(source);
    Map<String,byte[]> entries=entries(path);
    Document document=parseXml(entries.get("word/document.xml"));
    Element paragraph=(Element)document.getElementsByTagNameNS(W,"p").item(0);
    Element start=document.createElementNS(W,"w:commentRangeStart");
    start.setAttributeNS(W,"w:id","10");
    Node first=paragraph.getFirstChild();
    paragraph.insertBefore(start,first);
    Element end=document.createElementNS(W,"w:commentRangeEnd");
    end.setAttributeNS(W,"w:id","10");
    paragraph.appendChild(end);
    Element run=document.createElementNS(W,"w:r");
    Element reference=document.createElementNS(W,"w:commentReference");
    reference.setAttributeNS(W,"w:id","10");
    run.appendChild(reference);paragraph.appendChild(run);
    entries.put("word/document.xml",serialize(document));
    writeEntries(path,entries);
    return path;
  }

  private static byte[] serialize(Document document) throws Exception {
    TransformerFactory factory=TransformerFactory.newInstance();
    Transformer transformer=factory.newTransformer();
    transformer.setOutputProperty(javax.xml.transform.OutputKeys.ENCODING,"UTF-8");
    transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION,"no");
    ByteArrayOutputStream output=new ByteArrayOutputStream();
    transformer.transform(new javax.xml.transform.dom.DOMSource(document),
        new javax.xml.transform.stream.StreamResult(output));
    return output.toByteArray();
  }

  private static HandbookResult result(Issue... issues) {
    List<Issue> taskIssues=Arrays.stream(issues).filter(i->i.ruleCode().startsWith("HB-TASK")).toList();
    List<Issue> proposalIssues=Arrays.stream(issues).filter(i->!i.ruleCode().startsWith("HB-TASK")).toList();
    int failures=(int)Arrays.stream(issues).filter(i->i.status()==RuleStatus.FAIL).count();
    int reviews=(int)Arrays.stream(issues).filter(i->i.status()==RuleStatus.REVIEW).count();
    Overall overall=failures>0?Overall.HAS_ISSUES:Overall.NO_ISSUES_IN_CHECKED_SCOPE;
    return new HandbookResult("1.0","handbook-2026-12-v1",overall,failures,reviews,List.of(
            material(MaterialType.TASK_ASSIGNMENT,"任务书",taskIssues),material(MaterialType.PROPOSAL,"开题报告",proposalIssues)));
  }

  private static Material material(MaterialType type,String name,List<Issue> issues) {
    List<Issue> values=issues.isEmpty()?List.of(issue("HB-EMPTY-"+type,"材料状态",RuleStatus.PASS,"已检查",name)):issues;
    return new Material(type,name,Recognition.FOUND,Coverage.CHECKED,
        (int)values.stream().filter(i->i.status()==RuleStatus.FAIL).count(),values);
  }

  private static Issue issue(String code,String name,RuleStatus status,String message,String location) {
    return new Issue(code,name,status,message,location);
  }

  private static Map<String,byte[]> entries(Path path) throws IOException {
    Map<String,byte[]> result=new LinkedHashMap<>();
    try(ZipFile zip=new ZipFile(path.toFile())) {
      var enumeration=zip.entries();byte[] buffer=new byte[8192];
      while(enumeration.hasMoreElements()) {
        ZipEntry entry=enumeration.nextElement();
        try(InputStream input=zip.getInputStream(entry);ByteArrayOutputStream output=new ByteArrayOutputStream()) {
          input.transferTo(output);result.put(entry.getName(),output.toByteArray());
        }
      }
    }
    return result;
  }

  private static void writeEntries(Path path,Map<String,byte[]> entries) throws IOException {
    try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(path))) {
      for(var entry:entries.entrySet()) entry(zip,entry.getKey(),entry.getValue());
    }
  }

  private static void entry(ZipOutputStream zip,String name,String value) throws IOException {
    entry(zip,name,value.getBytes(StandardCharsets.UTF_8));
  }

  private static void entry(ZipOutputStream zip,String name,byte[] value) throws IOException {
    zip.putNextEntry(new ZipEntry(name));zip.write(value);zip.closeEntry();
  }

  private static boolean containsRelationship(byte[] bytes,String relation) throws Exception {
    var rels=parseXml(bytes).getElementsByTagNameNS(R,"Relationship");
    for(int i=0;i<rels.getLength();i++) if(((Element)rels.item(i)).getAttribute("Type").endsWith("/"+relation)) return true;
    return false;
  }

  private static boolean containsContentType(byte[] bytes,String part) throws Exception {
    var overrides=parseXml(bytes).getElementsByTagNameNS(CT,"Override");
    for(int i=0;i<overrides.getLength();i++) if(((Element)overrides.item(i)).getAttribute("PartName").equals(part)) return true;
    return false;
  }

  private static Document parseXml(byte[] bytes) throws Exception {
    var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
    factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
    factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");
    factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
  }
}
