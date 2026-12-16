package cn.luwneshacha.platform.handbook;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.CancellationException;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import org.xml.sax.*;

/** Untrusted package boundary. Never resolves relationships or writes package entries to disk. */
final class HandbookDocxReader {
  static final String W="http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  private static final String MC="http://schemas.openxmlformats.org/markup-compatibility/2006";
  private static final int XML_LIMIT=20*1024*1024;
  private static final int XML_DEPTH_LIMIT=128;
  private static final long PACKAGE_LIMIT=200L*1024*1024;
  record Line(String text,String location,String row,String cell,boolean drawing,boolean unresolved) {}
  record Block(int index,boolean table,String text,String style,boolean tocField,List<Line> lines) {}
  record ReadDocument(List<Block> blocks,Document document,Map<String,Element> anchors) {}

  List<Block> read(Path path) {
    return readDocument(path).blocks();
  }

  ReadDocument readDocument(Path path) {
    return readDocument(path,System.nanoTime()+java.time.Duration.ofMinutes(2).toNanos());
  }

  ReadDocument readDocument(Path path,long deadline) {
    Budget budget=new Budget(deadline);
    try(var zip=new ZipFile(path.toFile())) {
      if(zip.size()>5000) throw invalid("文件包含过多部件");
      Set<String> names=new HashSet<>();
      byte[] document=null,types=null,relationships=null;
      long expanded=0;
      var entries=zip.entries();
      byte[] buffer=new byte[8192];
      while(entries.hasMoreElements()) {
        budget.check();
        var entry=entries.nextElement();
        String name=entry.getName();
        if(!names.add(name) || name.startsWith("/") || name.contains("\\") ||
            Arrays.asList(name.split("/")).contains(".."))
          throw invalid("文件包含无效或重复的部件路径");
        if(name.toLowerCase(Locale.ROOT).contains("vbaproject") ||
            name.toLowerCase(Locale.ROOT).startsWith("word/activex/"))
          throw invalid("不支持含宏或活动控件的手册");
        boolean capture=Set.of("word/document.xml","[Content_Types].xml","_rels/.rels").contains(name);
        var bytes=capture?new ByteArrayOutputStream():null;
        try(var input=zip.getInputStream(entry)) {
          int n; long length=0;
          while((n=input.read(buffer))!=-1) {
            budget.check();
            expanded+=n;length+=n;
            if(expanded>PACKAGE_LIMIT || capture && length>XML_LIMIT) throw invalid("文件展开后超过安全大小");
            if(capture) bytes.write(buffer,0,n);
          }
        }
        if(capture) {
          if(name.equals("word/document.xml")) document=bytes.toByteArray();
          else if(name.equals("[Content_Types].xml")) types=bytes.toByteArray();
          else relationships=bytes.toByteArray();
        }
      }
      if(document==null || types==null || relationships==null) throw invalid("文件不是完整的 DOCX 文档");
      var contentTypes=xml(types,budget);
      boolean validType=false;
      var overrides=contentTypes.getElementsByTagNameNS("*","Override");
      for(int i=0;i<overrides.getLength();i++) {
        Element e=(Element)overrides.item(i);
        if(e.getAttribute("PartName").equals("/word/document.xml") &&
            e.getAttribute("ContentType").equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"))
          validType=true;
      }
      if(!validType) throw invalid("文件不是普通 DOCX 文档");
      var rels=xml(relationships,budget).getElementsByTagNameNS("*","Relationship");
      boolean main=false;
      for(int i=0;i<rels.getLength();i++) {
        Element e=(Element)rels.item(i);
        if(e.getAttribute("Type").equals("http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument") &&
            Set.of("word/document.xml","/word/document.xml").contains(e.getAttribute("Target")) &&
            !e.getAttribute("TargetMode").equals("External")) main=true;
      }
      if(!main) throw invalid("缺少文档主部件关系");
      Document doc=xml(document,budget);
      Element root=doc.getDocumentElement();
      checkDepth(root,budget);
      if(!W.equals(root.getNamespaceURI()) || !"document".equals(root.getLocalName())) throw invalid("无效的 Word 文档主部件");
      var bodies=children(root,"body",budget);
      if(bodies.size()!=1) throw invalid("文档正文结构异常");
      List<Block> result=new ArrayList<>();
      Map<String,Element> anchors=new HashMap<>();
      var children=blocks(bodies.getFirst(),budget);
      int block=0;
      for(Element e:children) {
        budget.check();
        if(e.getLocalName().equals("p")) {
          String style="";
          var styles=e.getElementsByTagNameNS(W,"pStyle");
          if(styles.getLength()>0) style=((Element)styles.item(0)).getAttributeNS(W,"val");
          String instructions="";
          instructions=instructions(e,budget);
          String location="正文块 "+(block+1);
          anchors.put(location,e);
          result.add(new Block(block,false,text(e),style,instructions.matches("(?is).*\\b(?:TOC|PAGEREF)\\b.*"),
              List.of(new Line(text(e),location,location,location,hasDrawing(e),unresolved(e)))));
        } else if(e.getLocalName().equals("tbl")) {
          List<Line> lines=new ArrayList<>();
          var rows=children(e,"tr",budget);int row=0;
          for(Element tr:rows) {
            budget.check();
            row++;int col=0;
            for(Element tc:children(tr,"tc",budget)) {
              col++;
              String rowKey="正文块 "+(block+1)+"，表格第 "+row+" 行";
              String cellKey=rowKey+"第 "+col+" 格";
              cellLines(tc,rowKey,cellKey,0,lines,anchors,budget);
            }
          }
          result.add(new Block(block,true,text(e),"",false,List.copyOf(lines)));
        }
        block++;
      }
      return new ReadDocument(List.copyOf(result),doc,Map.copyOf(anchors));
    } catch(HandbookDocumentException|CancellationException error) { throw error; }
    catch(Exception error) { throw new HandbookDocumentException("无法读取 DOCX，请检查文件是否损坏或加密",error); }
  }
  private static boolean hasDrawing(Element e) {
    if(hidden(e) || MC.equals(e.getNamespaceURI()) && "AlternateContent".equals(e.getLocalName())) return false;
    if(W.equals(e.getNamespaceURI()) && Set.of("drawing","pict","object").contains(e.getLocalName())) return true;
    for(Node child=e.getFirstChild();child!=null;child=child.getNextSibling())
      if(child instanceof Element element && hasDrawing(element)) return true;
    return false;
  }
  private static String text(Node node) {
    if(node instanceof Element e && W.equals(e.getNamespaceURI())) {
      if(Set.of("del","moveFrom","instrText","drawing","pict","object","txbxContent").contains(e.getLocalName())) return "";
      if(e.getLocalName().equals("t")) return e.getTextContent();
      if(Set.of("br","tab","cr").contains(e.getLocalName())) return " ";
    }
    if(node instanceof Element e && MC.equals(e.getNamespaceURI()) && "AlternateContent".equals(e.getLocalName())) return "";
    StringBuilder text=new StringBuilder();
    for(Node child=node.getFirstChild();child!=null;child=child.getNextSibling()) text.append(text(child));
    return text.toString();
  }
  static Document parseXml(byte[] bytes) {
    return parseXml(bytes,System.nanoTime()+java.time.Duration.ofMinutes(2).toNanos());
  }
  static Document parseXml(byte[] bytes,long deadline) {
    if(bytes==null || bytes.length>XML_LIMIT) throw invalid("文档 XML 部件超出安全大小");
    try {
      Budget budget=new Budget(deadline);
      Document result=xml(bytes,budget);
      checkDepth(result.getDocumentElement(),budget);
      return result;
    } catch(HandbookDocumentException|CancellationException error) {throw error;}
    catch(Exception error) {throw new HandbookDocumentException("无法解析 DOCX XML 部件",error);}
  }
  private static Document xml(byte[] bytes,Budget budget) throws Exception {
    budget.check();
    var factory=DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
    factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
    var builder=factory.newDocumentBuilder();
    builder.setErrorHandler(new ErrorHandler() {
      public void warning(SAXParseException e) throws SAXException {throw e;}
      public void error(SAXParseException e) throws SAXException {throw e;}
      public void fatalError(SAXParseException e) throws SAXException {throw e;}
    });
    var result=builder.parse(new ByteArrayInputStream(bytes));
    budget.check();
    return result;
  }
  /** Walk iteratively so hostile nesting cannot overflow the Java call stack. */
  private static void checkDepth(Element root,Budget budget) {
    record Entry(Node node,int depth) {}
    Deque<Entry> pending=new ArrayDeque<>();
    pending.push(new Entry(root,1));
    while(!pending.isEmpty()) {
      budget.check();
      Entry entry=pending.pop();
      if(entry.depth()>XML_DEPTH_LIMIT) throw invalid("文档 XML 嵌套层级过深");
      for(Node child=entry.node().getLastChild();child!=null;child=child.getPreviousSibling())
        if(child instanceof Element) pending.push(new Entry(child,entry.depth()+1));
    }
  }
  private static boolean hidden(Element e) {return W.equals(e.getNamespaceURI()) && Set.of("del","moveFrom").contains(e.getLocalName());}
  private static boolean unresolved(Element e) {
    if(hidden(e)) return false;
    if(MC.equals(e.getNamespaceURI()) && "AlternateContent".equals(e.getLocalName())) return true;
    if(W.equals(e.getNamespaceURI()) && Set.of("drawing","pict","object","txbxContent").contains(e.getLocalName())) return false;
    for(Node child=e.getFirstChild();child!=null;child=child.getNextSibling())
      if(child instanceof Element element && unresolved(element)) return true;
    return false;
  }
  private static int cellLines(Element parent,String rowKey,String cellKey,int paragraph,List<Line> lines,
      Map<String,Element> anchors,Budget budget) {
    for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling()) {
      budget.check();
      if(!(child instanceof Element e) || hidden(e)) continue;
      if(W.equals(e.getNamespaceURI()) && "p".equals(e.getLocalName())) {
        paragraph++;
        String location=cellKey+"，第 "+paragraph+" 段";
        lines.add(new Line(text(e),location,rowKey,cellKey,hasDrawing(e),unresolved(e)));
        anchors.put(location,e);
      } else if(MC.equals(e.getNamespaceURI()) || W.equals(e.getNamespaceURI()) && "tbl".equals(e.getLocalName())) {
        lines.add(new Line("",cellKey,rowKey,cellKey,false,true));
      } else if(wrapper(e)) paragraph=cellLines(e,rowKey,cellKey,paragraph,lines,anchors,budget);
    }
    return paragraph;
  }
  private static String instructions(Element e,Budget budget) {
    budget.check();
    if(hidden(e) || MC.equals(e.getNamespaceURI())) return "";
    if(W.equals(e.getNamespaceURI()) && "instrText".equals(e.getLocalName())) return e.getTextContent();
    if(W.equals(e.getNamespaceURI()) && "fldSimple".equals(e.getLocalName())) return e.getAttributeNS(W,"instr");
    StringBuilder value=new StringBuilder();
    for(Node child=e.getFirstChild();child!=null;child=child.getNextSibling())
      if(child instanceof Element element) value.append(instructions(element,budget));
    return value.toString();
  }
  private static List<Element> blocks(Element parent,Budget budget) {
    List<Element> result=new ArrayList<>();
    for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling()) {
      budget.check();
      if(!(child instanceof Element e) || hidden(e)) continue;
      if(W.equals(e.getNamespaceURI()) && Set.of("p","tbl").contains(e.getLocalName())) result.add(e);
      else if(wrapper(e)) result.addAll(blocks(e,budget));
    }
    return result;
  }
  private static List<Element> children(Element parent,String name,Budget budget) {
    List<Element> result=new ArrayList<>();
    for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling()) {
      budget.check();
      if(!(child instanceof Element e) || hidden(e)) continue;
      if(W.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) result.add(e);
      else if(wrapper(e)) result.addAll(children(e,name,budget));
    }
    return result;
  }
  private static boolean wrapper(Element e) {
    return W.equals(e.getNamespaceURI()) && Set.of("sdt","sdtContent","customXml","ins","moveTo").contains(e.getLocalName());
  }
  private static final class Budget {
    private final long deadline;
    Budget(long deadline) {this.deadline=deadline;}
    void check() {
      if(Thread.currentThread().isInterrupted() || System.nanoTime()-deadline>=0)
        throw new CancellationException("手册解析已取消或超时");
    }
  }
  private static HandbookDocumentException invalid(String message) {return new HandbookDocumentException(message);}
}
