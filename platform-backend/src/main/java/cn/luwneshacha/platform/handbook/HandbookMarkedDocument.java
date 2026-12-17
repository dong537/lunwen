package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.RuleStatus;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.zip.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.springframework.stereotype.Component;
import org.w3c.dom.*;

/** Adds review comments to a copy of an uploaded DOCX without changing its source text. */
@Component
final class HandbookMarkedDocument {
  static final class TooLarge extends IOException {}
  private static final String W=HandbookDocxReader.W;
  private static final String R="http://schemas.openxmlformats.org/package/2006/relationships";
  private static final String CT="http://schemas.openxmlformats.org/package/2006/content-types";
  private static final String COMMENTS_REL="http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments";
  private static final String COMMENTS_TYPE="application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml";
  private static final String COMMENTS_PART="word/comments.xml";
  private static final long BUDGET_NANOS=Duration.ofMinutes(2).toNanos();
  private static final Set<String> MATERIAL_HEADINGS=Set.of("任务书","开题报告","中期检查表","指导记录",
      "指导教师评语","评阅教师评语","答辩记录表","答辩小组评语","成绩汇总表");

  private final HandbookDocxReader reader=new HandbookDocxReader();

  void generate(Path original,Path marked,HandbookResult result) throws IOException {
    if(original==null || marked==null || result==null) throw new IllegalArgumentException("DOCX generation inputs are required");
    long deadline=System.nanoTime()+BUDGET_NANOS;
    var parsed=reader.readDocument(original,deadline);
    List<HandbookResult.Issue> issues=result.materials().stream().flatMap(material->material.issues().stream())
        .filter(issue->issue.status()==RuleStatus.FAIL).toList();
    Path target=marked.toAbsolutePath();
    Path parent=target.getParent();
    if(parent==null || !Files.isDirectory(parent)) throw new IOException("Marked DOCX output directory does not exist");
    Path temporary=Files.createTempFile(parent,".handbook-marked-",".docx");
    try {
      if(issues.isEmpty()) {
        copyPackage(original,temporary,deadline);
      } else {
        Map<String,byte[]> replacements=buildParts(original,parsed.document(),parsed.anchors(),issues,deadline);
        writePackage(original,temporary,replacements,deadline);
      }
      check(deadline);
      if(Files.size(temporary)>HandbookFiles.MAX_BYTES)
        throw new TooLarge();
      try {Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
      catch(AtomicMoveNotSupportedException unsupported) {
        Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private static Map<String,byte[]> buildParts(Path original,Document document,Map<String,Element> anchors,
      List<HandbookResult.Issue> issues,long deadline) throws IOException {
    try(ZipFile zip=new ZipFile(original.toFile())) {
      byte[] relsBytes=readPart(zip,"word/_rels/document.xml.rels",deadline);
      byte[] typesBytes=readPart(zip,"[Content_Types].xml",deadline);
      if(relsBytes==null || typesBytes==null) throw invalid("DOCX 缺少批注所需的包关系部件");
      Document rels=HandbookDocxReader.parseXml(relsBytes,deadline);
      Document types=HandbookDocxReader.parseXml(typesBytes,deadline);
      requireRoot(rels,R,"Relationships","DOCX 部件关系无效");
      requireRoot(types,CT,"Types","DOCX 内容类型无效");

      Set<String> relationshipIds=new HashSet<>();
      Element commentsRelationship=null;
      NodeList relationships=rels.getDocumentElement().getElementsByTagNameNS(R,"Relationship");
      for(int i=0;i<relationships.getLength();i++) {
        check(deadline);
        Element relationship=(Element)relationships.item(i);
        String id=relationship.getAttribute("Id");
        if(id.isBlank() || !relationshipIds.add(id)) throw invalid("DOCX 包含重复或无效的关系编号");
        if(COMMENTS_REL.equals(relationship.getAttribute("Type"))) {
          if(commentsRelationship!=null) throw invalid("DOCX 包含多个批注部件关系");
          commentsRelationship=relationship;
        }
      }

      String commentsPath=COMMENTS_PART;
      if(commentsRelationship!=null) {
        String target=commentsRelationship.getAttribute("Target");
        if(!Set.of("comments.xml","/word/comments.xml").contains(target) ||
            "External".equals(commentsRelationship.getAttribute("TargetMode")))
          throw invalid("DOCX 批注关系指向了不支持的部件");
        if(zip.getEntry(commentsPath)==null) throw invalid("DOCX 批注关系缺少对应部件");
      }

      Document comments;
      byte[] existingComments=readPart(zip,commentsPath,deadline);
      if(existingComments==null) comments=newCommentsDocument();
      else {
        comments=HandbookDocxReader.parseXml(existingComments,deadline);
        requireRoot(comments,W,"comments","DOCX 批注部件无效");
      }
      if(commentsRelationship==null) {
        Element relation=rels.createElementNS(R,"Relationship");
        String id="rIdHandbookComments";int suffix=2;
        while(relationshipIds.contains(id)) id="rIdHandbookComments"+(suffix++);
        relation.setAttribute("Id",id);
        relation.setAttribute("Type",COMMENTS_REL);
        relation.setAttribute("Target","comments.xml");
        rels.getDocumentElement().appendChild(relation);
      }

      boolean typeFound=false;
      NodeList overrides=types.getDocumentElement().getElementsByTagNameNS(CT,"Override");
      for(int i=0;i<overrides.getLength();i++) {
        Element override=(Element)overrides.item(i);
        if("/word/comments.xml".equals(override.getAttribute("PartName"))) {
          if(!COMMENTS_TYPE.equals(override.getAttribute("ContentType")) || typeFound)
            throw invalid("DOCX 批注内容类型无效");
          typeFound=true;
        }
      }
      if(!typeFound) {
        Element override=types.createElementNS(CT,"Override");
        override.setAttribute("PartName","/word/comments.xml");
        override.setAttribute("ContentType",COMMENTS_TYPE);
        types.getDocumentElement().appendChild(override);
      }

      long nextId=nextCommentId(comments,document,deadline);
      Element body=first(document.getDocumentElement(),W,"body");
      if(body==null) throw invalid("DOCX 正文结构无效");
      for(HandbookResult.Issue issue:issues) {
        check(deadline);
        if(nextId>Integer.MAX_VALUE) throw invalid("DOCX 批注编号已耗尽");
        String id=Long.toString(nextId++);
        Element comment=comments.createElementNS(W,"w:comment");
        comment.setAttributeNS(W,"w:id",id);
        comment.setAttributeNS(W,"w:author","手册检查");
        comment.setAttributeNS(W,"w:initials","HB");
        Element paragraph=comments.createElementNS(W,"w:p");
        comment.appendChild(paragraph);
        Element anchor=resolveAnchor(issue,anchors,body,deadline);
        boolean documentLevel=anchor==null;
        if(documentLevel) anchor=appendDocumentLevelAnchorParagraph(document,body);
        appendCommentText(comments,paragraph,issue,documentLevel);
        comments.getDocumentElement().appendChild(comment);

        addRange(anchor,id);
      }

      Map<String,byte[]> parts=new HashMap<>();
      parts.put("word/document.xml",serialize(document,deadline));
      parts.put(COMMENTS_PART,serialize(comments,deadline));
      parts.put("word/_rels/document.xml.rels",serialize(rels,deadline));
      parts.put("[Content_Types].xml",serialize(types,deadline));
      return parts;
    } catch(HandbookDocumentException|CancellationException error) {throw error;}
    catch(IOException error) {throw error;}
    catch(Exception error) {throw new HandbookDocumentException("无法生成 DOCX 批注",error);}
  }

  private static long nextCommentId(Document comments,Document document,long deadline) {
    long max=-1;
    Set<Long> seen=new HashSet<>();
    NodeList nodes=comments.getDocumentElement().getElementsByTagNameNS(W,"comment");
    for(int i=0;i<nodes.getLength();i++) {
      check(deadline);
      Element comment=(Element)nodes.item(i);
      try {
        long id=Long.parseLong(comment.getAttributeNS(W,"id"));
        if(id<0 || id>Integer.MAX_VALUE || !seen.add(id)) throw invalid("DOCX 包含重复或无效的批注编号");
        max=Math.max(max,id);
      } catch(NumberFormatException error) {throw new HandbookDocumentException("DOCX 包含无效的批注编号",error);}
    }
    // Existing Word files can retain comment range/reference markers in the
    // document even when their comments part was edited or removed. Treat all
    // marker IDs as occupied so a newly generated comment cannot collide with
    // a stale range and become attached to the wrong comment.
    for(String localName:List.of("commentRangeStart","commentRangeEnd","commentReference")) {
      NodeList markers=document.getDocumentElement().getElementsByTagNameNS(W,localName);
      for(int i=0;i<markers.getLength();i++) {
        check(deadline);
        Element marker=(Element)markers.item(i);
        String raw=marker.getAttributeNS(W,"id");
        try {
          long id=Long.parseLong(raw);
          if(id<0 || id>Integer.MAX_VALUE) throw invalid("DOCX 包含无效的批注范围编号");
          seen.add(id);
          max=Math.max(max,id);
        } catch(NumberFormatException error) {
          throw new HandbookDocumentException("DOCX 包含无效的批注范围编号",error);
        }
      }
    }
    return max+1;
  }

  private static Document newCommentsDocument() {
    try {
      var factory=DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
      Document comments=factory.newDocumentBuilder().newDocument();
      Element root=comments.createElementNS(W,"w:comments");
      root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI,"xmlns:w",W);
      comments.appendChild(root);
      return comments;
    } catch(Exception error) {throw new HandbookDocumentException("无法初始化 DOCX 批注部件",error);}
  }

  private static void appendCommentText(Document comments,Element paragraph,HandbookResult.Issue issue,boolean documentLevel) {
    boolean thesisComment=isBodyFormatIssue(issue) || !documentLevel && issue.ruleCode().startsWith("REF-");
    String value=thesisComment?issue.message():"[未通过] "+issue.ruleName()+" ("+issue.ruleCode()+")\n"+
        issue.message()+"\n位置："+(documentLevel?"文档级批注：未能精确定位到原文段落":issue.location());
    String[] lines=value.split("\\R",-1);
    for(int i=0;i<lines.length;i++) {
      if(i>0) {
        Element run=comments.createElementNS(W,"w:r");
        run.appendChild(comments.createElementNS(W,"w:br"));
        paragraph.appendChild(run);
      }
      Element run=comments.createElementNS(W,"w:r");
      Element text=comments.createElementNS(W,"w:t");
      text.setTextContent(lines[i]);
      run.appendChild(text);paragraph.appendChild(run);
    }
  }

  private static boolean isBodyFormatIssue(HandbookResult.Issue issue) {
    return issue.status()==HandbookResult.RuleStatus.FAIL &&
        issue.ruleCode().matches("HB-(?:TASK|PROP)-FORMAT-(?:HEADING-)?FAIL-\\d+(?:-[A-Z0-9-]+)?");
  }

  private static Element resolveAnchor(HandbookResult.Issue issue,Map<String,Element> anchors,Element body,long deadline) {
    Element exact=anchors.get(issue.location());
    if(exact!=null) return exact;
    String[] parts=issue.location().split("\\s*/\\s*",2);
    if(parts.length!=2) return null;
    String material=normalize(parts[0]);
    String label=normalize(parts[1]);
    if(!Set.of("任务书","开题报告").contains(material) || label.isEmpty()) return null;

    List<Element> paragraphs=new ArrayList<>();
    NodeList nodes=body.getElementsByTagNameNS(W,"p");
    for(int i=0;i<nodes.getLength();i++) {
      check(deadline);
      paragraphs.add((Element)nodes.item(i));
    }
    int materialHeading=-1;
    for(int i=0;i<paragraphs.size();i++) {
      check(deadline);
      String text=normalize(paragraphs.get(i).getTextContent());
      if(isMaterialHeading(text,material)) {
        if(materialHeading>=0) return null;
        materialHeading=i;
      }
    }
    if(materialHeading<0) return null;
    int end=paragraphs.size();
    for(int i=materialHeading+1;i<paragraphs.size();i++) {
      check(deadline);
      String text=normalize(paragraphs.get(i).getTextContent());
      if(MATERIAL_HEADINGS.stream().anyMatch(heading->isMaterialHeading(text,heading))) {end=i;break;}
    }
    List<Element> matches=new ArrayList<>();
    for(int i=materialHeading+1;i<end;i++) {
      check(deadline);
      String text=normalize(paragraphs.get(i).getTextContent());
      String searchable=label.endsWith("签名")?label.substring(0,label.length()-2)+"(签名)":label;
      if(text.equals(label) || text.startsWith(label+":") || text.startsWith(label+"：") ||
          text.equals(searchable) || text.startsWith(searchable+":") || text.startsWith(searchable+"："))
        matches.add(paragraphs.get(i));
    }
    return matches.size()==1?matches.getFirst():null;
  }

  private static boolean isMaterialHeading(String text,String material) {
    return text.equals(material) || text.endsWith(material) &&
        (text.startsWith("山东石油化工学院") || text.startsWith("本科生") || text.startsWith("毕业设计"));
  }

  private static String normalize(String value) {
    return java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC)
        .replaceAll("[\\s\\u00a0\\u3000\\u200b\\ufeff]","");
  }

  private static Element appendDocumentLevelAnchorParagraph(Document document,Element body) {
    Element paragraph=appendEmptyAnchorParagraph(document,body);
    Element run=document.createElementNS(W,"w:r");
    Element text=document.createElementNS(W,"w:t");
    text.setTextContent("\u200B");
    run.appendChild(text);
    paragraph.appendChild(run);
    return paragraph;
  }

  private static Element appendEmptyAnchorParagraph(Document document,Element body) {
    Element paragraph=document.createElementNS(W,"w:p");
    Element section=null;
    for(Node child=body.getFirstChild();child!=null;child=child.getNextSibling())
      if(child instanceof Element element && W.equals(element.getNamespaceURI()) && "sectPr".equals(element.getLocalName())) section=element;
    body.insertBefore(paragraph,section);
    return paragraph;
  }

  private static void addRange(Element paragraph,String id) {
    Document document=paragraph.getOwnerDocument();
    ensureWordNamespace(document.getDocumentElement());
    Element start=document.createElementNS(W,"w:commentRangeStart");
    start.setAttributeNS(W,"w:id",id);
    Node first=paragraph.getFirstChild();
    Node insertion=first instanceof Element element && W.equals(element.getNamespaceURI()) &&
        "pPr".equals(element.getLocalName())?first.getNextSibling():first;
    paragraph.insertBefore(start,insertion);
    Element end=document.createElementNS(W,"w:commentRangeEnd");
    end.setAttributeNS(W,"w:id",id);
    paragraph.appendChild(end);
    Element run=document.createElementNS(W,"w:r");
    Element reference=document.createElementNS(W,"w:commentReference");
    reference.setAttributeNS(W,"w:id",id);
    run.appendChild(reference);paragraph.appendChild(run);
  }

  private static void ensureWordNamespace(Element root) {
    String bound=root.lookupNamespaceURI("w");
    if(bound==null) root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI,"xmlns:w",W);
    else if(!W.equals(bound)) throw invalid("DOCX 的 w 前缀已绑定到其他命名空间");
  }

  private static byte[] serialize(Document document,long deadline) throws Exception {
    check(deadline);
    TransformerFactory factory=TransformerFactory.newInstance();
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET,"");
    Transformer transformer=factory.newTransformer();
    transformer.setOutputProperty(OutputKeys.ENCODING,"UTF-8");
    transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION,"no");
    ByteArrayOutputStream output=new ByteArrayOutputStream();
    transformer.transform(new DOMSource(document),new StreamResult(output));
    check(deadline);
    if(output.size()>20*1024*1024) throw invalid("DOCX 批注 XML 超出安全大小");
    return output.toByteArray();
  }

  private static void writePackage(Path original,Path output,Map<String,byte[]> replacements,long deadline) throws IOException {
    try(ZipFile source=new ZipFile(original.toFile());ZipOutputStream target=new ZipOutputStream(Files.newOutputStream(output))) {
      Set<String> written=new HashSet<>();
      var entries=source.entries();byte[] buffer=new byte[8192];
      while(entries.hasMoreElements()) {
        check(deadline);
        ZipEntry entry=entries.nextElement();
        byte[] replacement=replacements.get(entry.getName());
        target.putNextEntry(copyMetadata(entry,replacement!=null));
        if(replacement!=null) {
          target.write(replacement);written.add(entry.getName());
        } else if(!entry.isDirectory()) {
          try(InputStream input=source.getInputStream(entry)) {
            for(int count;(count=input.read(buffer))!=-1;) {check(deadline);target.write(buffer,0,count);}
          }
        }
        target.closeEntry();
      }
      for(var part:replacements.entrySet()) {
        if(written.contains(part.getKey()) || source.getEntry(part.getKey())!=null) continue;
        check(deadline);
        target.putNextEntry(new ZipEntry(part.getKey()));target.write(part.getValue());target.closeEntry();
      }
    }
  }

  private static ZipEntry copyMetadata(ZipEntry source,boolean replacingContents) {
    ZipEntry target=new ZipEntry(source.getName());
    if(source.getTime()>=0) target.setTime(source.getTime());
    if(source.getComment()!=null) target.setComment(source.getComment());
    if(!replacingContents && source.getMethod()==ZipEntry.STORED) {
      target.setMethod(ZipEntry.STORED);target.setSize(source.getSize());
      target.setCompressedSize(source.getSize());target.setCrc(source.getCrc());
    } else target.setMethod(ZipEntry.DEFLATED);
    return target;
  }

  private static void copyPackage(Path original,Path output,long deadline) throws IOException {
    try(InputStream input=Files.newInputStream(original);OutputStream target=Files.newOutputStream(output)) {
      byte[] buffer=new byte[8192];
      for(int count;(count=input.read(buffer))!=-1;) {check(deadline);target.write(buffer,0,count);}
    }
  }

  private static byte[] readPart(ZipFile zip,String name,long deadline) throws IOException {
    ZipEntry entry=zip.getEntry(name);
    if(entry==null) return null;
    if(entry.getSize()>20*1024*1024) throw invalid("DOCX XML 部件超出安全大小");
    try(InputStream input=zip.getInputStream(entry);ByteArrayOutputStream output=new ByteArrayOutputStream()) {
      byte[] buffer=new byte[8192];
      for(int count;(count=input.read(buffer))!=-1;) {
        check(deadline);
        if(output.size()+count>20*1024*1024) throw invalid("DOCX XML 部件超出安全大小");
        output.write(buffer,0,count);
      }
      return output.toByteArray();
    }
  }

  private static void requireRoot(Document document,String namespace,String localName,String message) {
    Element root=document.getDocumentElement();
    if(root==null || !namespace.equals(root.getNamespaceURI()) || !localName.equals(root.getLocalName())) throw invalid(message);
  }

  private static Element first(Element parent,String namespace,String localName) {
    for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling())
      if(child instanceof Element element && namespace.equals(element.getNamespaceURI()) && localName.equals(element.getLocalName())) return element;
    return null;
  }

  private static void check(long deadline) {
    if(Thread.currentThread().isInterrupted()) throw new CancellationException("DOCX generation interrupted");
    if(System.nanoTime()-deadline>=0) throw new CancellationException("DOCX generation exceeded its two-minute budget");
  }

  private static HandbookDocumentException invalid(String message) {return new HandbookDocumentException(message);}
}
