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
