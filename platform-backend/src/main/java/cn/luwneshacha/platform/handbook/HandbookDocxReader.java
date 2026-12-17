package cn.luwneshacha.platform.handbook;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.CancellationException;
import cn.luwneshacha.thesis.document.SourceAddress;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import org.xml.sax.*;

/** Untrusted package boundary. Reads bounded internal parts, never follows external links or extracts to disk. */
final class HandbookDocxReader {
  static final String W="http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  private static final String R="http://schemas.openxmlformats.org/officeDocument/2006/relationships";
  private static final String PACKAGE_RELS="http://schemas.openxmlformats.org/package/2006/relationships";
  private static final String MC="http://schemas.openxmlformats.org/markup-compatibility/2006";
  private static final int XML_LIMIT=20*1024*1024;
  private static final int XML_DEPTH_LIMIT=128;
  private static final long PACKAGE_LIMIT=200L*1024*1024;
  private static final java.util.regex.Pattern NUMBERING_FIELD=java.util.regex.Pattern.compile(
      "^\\s*(?:SEQ|LISTNUM|AUTONUM(?:LGL|OUT)?)(?=\\s|$)",java.util.regex.Pattern.CASE_INSENSITIVE);
  record Line(String text,String location,String row,String cell,boolean drawing,boolean unresolved,
      SourceAddress source,HandbookDocxFormatting.Paragraph formatting,List<HandbookDocxFormatting.Run> runs,
      NumberingEvidence numbering,boolean embeddedImage) {}
  record NumberingEvidence(String label,Integer separatorSpaces,Integer formatTrailingSpaces,
      boolean automatic,boolean uncertain,String suffix) {
    static NumberingEvidence none() {return new NumberingEvidence(null,null,null,false,false,null);}
    static NumberingEvidence unknown() {return new NumberingEvidence(null,null,null,true,true,null);}
  }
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
      Map<String,Long> partLengths=new HashMap<>();
      byte[] document=null,types=null,relationships=null,styles=null,documentRelationships=null,numbering=null;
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
        boolean capture=Set.of("word/document.xml","word/styles.xml","word/numbering.xml",
            "word/_rels/document.xml.rels","[Content_Types].xml","_rels/.rels").contains(name);
        var bytes=capture?new ByteArrayOutputStream():null;
        long length=0;
        try(var input=zip.getInputStream(entry)) {
          int n;
          while((n=input.read(buffer))!=-1) {
            budget.check();
            expanded+=n;length+=n;
            if(expanded>PACKAGE_LIMIT || capture && length>XML_LIMIT) throw invalid("文件展开后超过安全大小");
            if(capture) bytes.write(buffer,0,n);
          }
        }
        if(!entry.isDirectory()) partLengths.put(name,length);
        if(capture) {
          if(name.equals("word/document.xml")) document=bytes.toByteArray();
          else if(name.equals("word/styles.xml")) styles=bytes.toByteArray();
          else if(name.equals("word/numbering.xml")) numbering=bytes.toByteArray();
          else if(name.equals("word/_rels/document.xml.rels")) documentRelationships=bytes.toByteArray();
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
      Document styleDocument=styles==null?null:xml(styles,budget);
      Document documentRels=documentRelationships==null?null:parseXml(documentRelationships,deadline);
      RelatedParts related=new RelatedParts(documentRels,contentTypes,partLengths,budget);
      Document theme=related.xmlPart(zip,"theme","application/vnd.openxmlformats-officedocument.theme+xml",budget);
      Document settings=related.xmlPart(zip,"settings","application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml",budget);
      HandbookDocxFormatting.Sheet formatting=HandbookDocxFormatting.Sheet.parse(styleDocument,theme,settings);
      boolean numberingLinked=hasNumberingRelationship(documentRelationships,budget)
          && hasNumberingContentType(contentTypes);
      Document numberingDocument=null;
      if(numberingLinked && numbering!=null) {
        try {numberingDocument=xml(numbering,budget);}
        catch(HandbookDocumentException invalidNumbering) {
          // Keep the source document inspectable; unresolved list numbering becomes REVIEW evidence.
          numberingLinked=false;
        }
      } else numberingLinked=false;
      NumberingResolver numberingResolver=new NumberingResolver(numberingDocument,numberingLinked,styleDocument);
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
          var paragraphStyles=e.getElementsByTagNameNS(W,"pStyle");
          if(paragraphStyles.getLength()>0) style=((Element)paragraphStyles.item(0)).getAttributeNS(W,"val");
          String instructions="";
          instructions=instructions(e,budget);
          String location="正文块 "+(block+1);
          anchors.put(location,e);
          result.add(new Block(block,false,text(e),style,instructions.matches("(?is).*\\b(?:TOC|PAGEREF)\\b.*"),
              List.of(line(e,location,location,location,formatting,numberingResolver,related))));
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
              cellLines(tc,rowKey,cellKey,0,lines,anchors,formatting,numberingResolver,related,budget);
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
  private static final class RelatedParts {
    private static final String CT="http://schemas.openxmlformats.org/package/2006/content-types";
    private final Map<String,List<Element>> byId=new HashMap<>(),byType=new HashMap<>();
    private final Map<String,String> overrides=new HashMap<>(),defaults=new HashMap<>();
    private final Map<String,Long> lengths;
    private final Budget budget;
    RelatedParts(Document document,Document types,Map<String,Long> lengths,Budget budget) {
      this.lengths=Map.copyOf(lengths);this.budget=budget;
      Element root=document==null?null:document.getDocumentElement();
      if(root!=null && PACKAGE_RELS.equals(root.getNamespaceURI()) && "Relationships".equals(root.getLocalName())) {
        for(Node node=root.getFirstChild();node!=null;node=node.getNextSibling()) {
          budget.check();
          if(node instanceof Element e && PACKAGE_RELS.equals(e.getNamespaceURI()) && "Relationship".equals(e.getLocalName())) {
            byId.computeIfAbsent(e.getAttribute("Id"),ignored->new ArrayList<>()).add(e);
            byType.computeIfAbsent(e.getAttribute("Type"),ignored->new ArrayList<>()).add(e);
          }
        }
      }
      Element typeRoot=types.getDocumentElement();
      Set<String> duplicateOverrides=new HashSet<>(),duplicateDefaults=new HashSet<>();
      if(CT.equals(typeRoot.getNamespaceURI()) && "Types".equals(typeRoot.getLocalName())) {
        for(Node node=typeRoot.getFirstChild();node!=null;node=node.getNextSibling()) {
          budget.check();
          if(!(node instanceof Element e) || !CT.equals(e.getNamespaceURI())) continue;
          if("Override".equals(e.getLocalName()))
            declaration(overrides,duplicateOverrides,e.getAttribute("PartName"),e.getAttribute("ContentType"));
          else if("Default".equals(e.getLocalName()))
            declaration(defaults,duplicateDefaults,e.getAttribute("Extension").toLowerCase(Locale.ROOT),e.getAttribute("ContentType"));
        }
      }
      duplicateOverrides.forEach(key->overrides.put(key,""));
      duplicateDefaults.forEach(key->defaults.put(key,""));
    }
    private static void declaration(Map<String,String> values,Set<String> duplicates,String key,String type) {
      if(values.putIfAbsent(key,type)!=null) duplicates.add(key);
    }
    Document xmlPart(ZipFile zip,String type,String expectedType,Budget budget) throws IOException {
      var matches=byType.getOrDefault(R+"/"+type,List.of());
      if(matches.size()!=1 || matches.getFirst().getAttribute("Id").isBlank()
          || byId.get(matches.getFirst().getAttribute("Id")).size()!=1) return null;
      String path=target(matches.getFirst());
      if(path==null || !expectedType.equals(contentType(path)) || !lengths.containsKey(path)) return null;
      if(lengths.get(path)>XML_LIMIT) throw invalid("文档 XML 部件超出安全大小");
      try(var input=zip.getInputStream(zip.getEntry(path));var output=new ByteArrayOutputStream()) {
        byte[] buffer=new byte[8192];int n;
        while((n=input.read(buffer))!=-1) {
          budget.check();
          if(output.size()+n>XML_LIMIT) throw invalid("文档 XML 部件超出安全大小");
          output.write(buffer,0,n);
        }
        try {return parseXml(output.toByteArray(),budget.deadline);}
        catch(HandbookDocumentException malformedOptionalPart) {return null;}
      }
    }
    boolean hasImage(Element element) {
      return hasImage(element,false);
    }
    private boolean hasImage(Element element,boolean imageContainer) {
      budget.check();
      if(hidden(element) || MC.equals(element.getNamespaceURI()) || W.equals(element.getNamespaceURI())
          && Set.of("object","txbxContent").contains(element.getLocalName())) return false;
      imageContainer|=W.equals(element.getNamespaceURI()) && Set.of("drawing","pict").contains(element.getLocalName());
      String id=null;
      if(imageContainer && "http://schemas.openxmlformats.org/drawingml/2006/main".equals(element.getNamespaceURI())
          && "blip".equals(element.getLocalName())) id=element.getAttributeNS(R,"embed");
      if(imageContainer && "urn:schemas-microsoft-com:vml".equals(element.getNamespaceURI())
          && "imagedata".equals(element.getLocalName())) id=element.getAttributeNS(R,"id");
      if(id!=null && !id.isBlank()) {
        var matches=byId.getOrDefault(id,List.of());
        if(matches.size()==1 && (R+"/image").equals(matches.getFirst().getAttribute("Type"))) {
          String path=target(matches.getFirst());
          String type=path==null?null:contentType(path);
          if(path!=null && lengths.getOrDefault(path,0L)>0 && type!=null && type.startsWith("image/")) return true;
        }
      }
      for(Node child=element.getFirstChild();child!=null;child=child.getNextSibling())
        if(child instanceof Element e && hasImage(e,imageContainer)) return true;
      return false;
    }
    private String contentType(String path) {
      if(overrides.containsKey("/"+path)) return overrides.get("/"+path);
      int dot=path.lastIndexOf('.');if(dot<0) return null;
      return defaults.get(path.substring(dot+1).toLowerCase(Locale.ROOT));
    }
    private static String target(Element relation) {
      String mode=relation.getAttribute("TargetMode");
      if(!mode.isBlank() && !"Internal".equalsIgnoreCase(mode)) return null;
      try {
        String raw=relation.getAttribute("Target");
        if(raw.isBlank() || raw.contains("\\")) return null;
        var uri=new java.net.URI(raw);
        if(uri.isAbsolute() || uri.getRawAuthority()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null) return null;
        String decoded=uri.getPath();
        if(decoded==null || decoded.contains("\\")) return null;
        var path=new java.net.URI(null,null,decoded,null);
        String resolved=new java.net.URI("/word/document.xml").resolve(path).normalize().getPath();
        if(!resolved.startsWith("/") || resolved.startsWith("/../") || resolved.equals("/..")) return null;
        return resolved.substring(1);
      } catch(java.net.URISyntaxException invalidTarget) {return null;}
    }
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
      if("tab".equals(e.getLocalName())) return "\t";
      if("br".equals(e.getLocalName())) return "\n";
      if("cr".equals(e.getLocalName())) return "\r";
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
  private static boolean hasNumberingRelationship(byte[] bytes,Budget budget) {
    if(bytes==null) return false;
    try {
      var rels=xml(bytes,budget).getElementsByTagNameNS("*","Relationship");
      List<Element> matches=new ArrayList<>();
      for(int i=0;i<rels.getLength();i++) {
        Element relation=(Element)rels.item(i);
        if("http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering"
            .equals(relation.getAttribute("Type"))) matches.add(relation);
      }
      if(matches.size()!=1) return false;
      Element relation=matches.getFirst();
      return !"External".equalsIgnoreCase(relation.getAttribute("TargetMode"))
          && Set.of("numbering.xml","/word/numbering.xml").contains(relation.getAttribute("Target"));
    } catch(CancellationException cancelled) {throw cancelled;}
    catch(Exception invalidRelationships) {return false;}
  }
  private static boolean hasNumberingContentType(Document contentTypes) {
    var overrides=contentTypes.getElementsByTagNameNS("*","Override");
    for(int i=0;i<overrides.getLength();i++) {
      Element override=(Element)overrides.item(i);
      if("/word/numbering.xml".equals(override.getAttribute("PartName"))
          && "application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"
              .equals(override.getAttribute("ContentType"))) return true;
    }
    return false;
  }
  private static Element directChild(Element parent,String localName) {
    if(parent==null) return null;
    for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling())
      if(child instanceof Element element && W.equals(element.getNamespaceURI())
          && localName.equals(element.getLocalName())) return element;
    return null;
  }
  private static List<Element> directChildren(Element parent,String localName) {
    if(parent==null) return List.of();
    List<Element> result=new ArrayList<>();
    for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling())
      if(child instanceof Element element && W.equals(element.getNamespaceURI())
          && localName.equals(element.getLocalName())) result.add(element);
    return List.copyOf(result);
  }
  private static String value(Element element) {
    return element==null?null:element.getAttributeNS(W,"val");
  }
  private static Integer nonNegativeInt(String raw) {
    try {int value=Integer.parseInt(raw);return value<0?null:value;}
    catch(RuntimeException invalid) {return null;}
  }

  private static final class NumberingResolver {
    private record Style(String basedOn,boolean hasNumbering) {}
    private record Styles(Map<String,Style> definitions,String defaultParagraphStyle,
        boolean defaultUnknown) {}
    private record Level(int start,String format,String text,String suffix,boolean supported) {}
    private record Definition(Level level,boolean supported) {}
    private final Map<String,Definition> definitions;
    private final Map<String,Style> styles;
    private final boolean stylesAvailable;
    private final String defaultParagraphStyle;
    private final boolean defaultStyleUnknown;
    private final boolean numberingAvailable;
    private final Map<String,Integer> counters=new HashMap<>();

    NumberingResolver(Document numbering,boolean numberingAvailable,Document styleDocument) {
      this.numberingAvailable=numberingAvailable && numbering!=null;
      this.definitions=this.numberingAvailable?parseDefinitions(numbering):Map.of();
      this.stylesAvailable=styleDocument!=null;
      Styles parsedStyles=parseStyles(styleDocument);
      this.styles=parsedStyles.definitions();
      this.defaultParagraphStyle=parsedStyles.defaultParagraphStyle();
      this.defaultStyleUnknown=parsedStyles.defaultUnknown();
    }

    NumberingEvidence resolve(Element paragraph) {
      Element pPr=directChild(paragraph,"pPr");
      Element numPr=directChild(pPr,"numPr");
      if(numPr==null) {
        NumberingEvidence styled=styleNumbering(paragraph,pPr);
        return hasNumberingField(paragraph) ? fieldNumbering() : styled;
      }
      Element numIdElement=directChild(numPr,"numId");
      if(numIdElement==null) return NumberingEvidence.unknown();
      String numId=value(numIdElement);
      if("0".equals(numId)) return NumberingEvidence.none();
      Integer levelIndex=nonNegativeInt(value(directChild(numPr,"ilvl")));
      if(levelIndex==null && directChild(numPr,"ilvl")!=null) return NumberingEvidence.unknown();
      if(levelIndex==null) levelIndex=0;
      if(levelIndex!=0 || nonNegativeInt(numId)==null || !numberingAvailable)
        return NumberingEvidence.unknown();
      Definition definition=definitions.get(numId);
      if(definition==null || !definition.supported() || definition.level()==null
          || !definition.level().supported()) return NumberingEvidence.unknown();
      Level level=definition.level();
      int number=counters.containsKey(numId)?counters.get(numId)+1:level.start();
      if(number<1) return NumberingEvidence.unknown();
      counters.put(numId,number);
      String label=level.text().replace("%1",String.valueOf(number));
      Integer spaces=switch(level.suffix()) {case "space" -> 1;case "nothing","tab" -> 0;default -> null;};
      int trailingSpaces=0;
      String levelText=level.text();
      while(trailingSpaces<levelText.length() && levelText.charAt(levelText.length()-1-trailingSpaces)==' ')
        trailingSpaces++;
      return new NumberingEvidence(label,spaces,trailingSpaces,true,false,level.suffix());
    }

    private static NumberingEvidence fieldNumbering() {
      return new NumberingEvidence("自动序号",null,null,true,false,null);
    }

    private static boolean hasNumberingField(Element element) {
      return hasNumberingField(element,new ArrayDeque<>());
    }

    private static boolean hasNumberingField(Element element,Deque<FieldInstruction> fields) {
      if(hidden(element) || MC.equals(element.getNamespaceURI())) return false;
      if(W.equals(element.getNamespaceURI())) {
        String name=element.getLocalName();
        if("fldSimple".equals(name)) {
          if(isNumberingInstruction(element.getAttributeNS(W,"instr"))) return true;
          // Simple-field display content is not instruction text for an enclosing complex field.
          return hasNestedNumberingField(element,new ArrayDeque<>());
        }
        if("fldChar".equals(name)) {
          String type=element.getAttributeNS(W,"fldCharType");
          if("begin".equals(type)) {
            if(!fields.isEmpty() && fields.peek().instructionOpen) fields.peek().instruction.append(' ');
            fields.push(new FieldInstruction());
          } else if("separate".equals(type) && !fields.isEmpty()) {
            FieldInstruction field=fields.peek();
            if(field.instructionOpen) {
              field.instructionOpen=false;
              if(isNumberingInstruction(field.instruction.toString())) return true;
            }
          } else if("end".equals(type) && !fields.isEmpty()) {
            FieldInstruction field=fields.pop();
            if(field.instructionOpen && isNumberingInstruction(field.instruction.toString())) return true;
          }
        } else if("instrText".equals(name) && !fields.isEmpty() && fields.peek().instructionOpen) {
          fields.peek().instruction.append(element.getTextContent());
        }
      }
      for(Node child=element.getFirstChild();child!=null;child=child.getNextSibling())
        if(child instanceof Element childElement && hasNumberingField(childElement,fields)) return true;
      return false;
    }

    private static boolean hasNestedNumberingField(Element element,Deque<FieldInstruction> fields) {
      for(Node child=element.getFirstChild();child!=null;child=child.getNextSibling())
        if(child instanceof Element childElement && hasNumberingField(childElement,fields)) return true;
      return false;
    }

    private static boolean isNumberingInstruction(String instruction) {
      return NUMBERING_FIELD.matcher(instruction).find();
    }

    private static final class FieldInstruction {
      private final StringBuilder instruction=new StringBuilder();
      private boolean instructionOpen=true;
    }

    private NumberingEvidence styleNumbering(Element paragraph,Element pPr) {
      String styleId=value(directChild(pPr,"pStyle"));
      if(styleId==null || styleId.isBlank()) {
        if(!stylesAvailable || defaultStyleUnknown) return NumberingEvidence.unknown();
        styleId=defaultParagraphStyle;
        if(styleId==null) return NumberingEvidence.none();
      }
      if(!stylesAvailable) return NumberingEvidence.unknown();
      Set<String> visited=new HashSet<>();
      String current=styleId;
      while(current!=null && !current.isBlank()) {
        if(!visited.add(current)) return NumberingEvidence.unknown();
        Style style=styles.get(current);
        if(style==null) return NumberingEvidence.unknown();
        if(style.hasNumbering()) return NumberingEvidence.unknown();
        current=style.basedOn();
      }
      return NumberingEvidence.none();
    }

    private static Styles parseStyles(Document document) {
      if(document==null) return new Styles(Map.of(),null,true);
      Map<String,Style> result=new HashMap<>();
      Set<String> duplicateIds=new HashSet<>();
      String defaultStyle=null;
      int defaultCount=0;
      boolean defaultUnknown=false;
      var nodes=document.getElementsByTagNameNS(W,"style");
      for(int i=0;i<nodes.getLength();i++) {
        Element style=(Element)nodes.item(i);
        if(!"paragraph".equals(style.getAttributeNS(W,"type"))) continue;
        String styleId=style.getAttributeNS(W,"styleId");
        String defaultValue=style.getAttributeNS(W,"default");
        boolean isDefault="1".equals(defaultValue) || "true".equalsIgnoreCase(defaultValue);
        if(!defaultValue.isBlank() && !isDefault && !"0".equals(defaultValue)
            && !"false".equalsIgnoreCase(defaultValue)) defaultUnknown=true;
        if(isDefault) {
          defaultCount++;
          if(styleId.isBlank()) defaultUnknown=true;
          else defaultStyle=styleId;
        }
        if(styleId.isBlank()) continue;
        if(result.containsKey(styleId)) {
          result.remove(styleId);
          duplicateIds.add(styleId);
          continue;
        }
        if(duplicateIds.contains(styleId)) continue;
        Element pPr=directChild(style,"pPr");
        String basedOn=value(directChild(style,"basedOn"));
        result.put(styleId,new Style(basedOn,directChild(pPr,"numPr")!=null));
      }
      if(defaultCount>1 || defaultStyle!=null && duplicateIds.contains(defaultStyle)) defaultUnknown=true;
      return new Styles(Map.copyOf(result),defaultStyle,defaultUnknown);
    }

    private static Map<String,Definition> parseDefinitions(Document numbering) {
      Map<String,Level> abstractLevels=new HashMap<>();
      Set<String> invalidAbstracts=new HashSet<>();
      var abstracts=numbering.getElementsByTagNameNS(W,"abstractNum");
      for(int i=0;i<abstracts.getLength();i++) {
        Element abstractNum=(Element)abstracts.item(i);
        String abstractId=abstractNum.getAttributeNS(W,"abstractNumId");
        if(abstractId.isBlank() || abstractLevels.containsKey(abstractId) || invalidAbstracts.contains(abstractId)) {
          invalidAbstracts.add(abstractId);abstractLevels.remove(abstractId);continue;
        }
        List<Element> levelElements=directChildren(abstractNum,"lvl");
        Element multiLevelType=directChild(abstractNum,"multiLevelType");
        String type=value(multiLevelType);
        Element levelZero=null;boolean duplicateZero=false;
        for(Element level:levelElements) {
          Integer ilvl=nonNegativeInt(level.getAttributeNS(W,"ilvl"));
          if(ilvl!=null && ilvl==0) {if(levelZero!=null) duplicateZero=true;levelZero=level;}
        }
        boolean typeSupported=type==null || type.isBlank() || Set.of("singleLevel", "multilevel",
            "hybridMultilevel").contains(type);
        boolean supported=typeSupported && levelZero!=null && !duplicateZero
            && directChild(abstractNum,"numStyleLink")==null && directChild(abstractNum,"styleLink")==null;
        abstractLevels.put(abstractId,levelZero==null?null:parseLevel(levelZero,supported));
      }
      Map<String,Definition> result=new HashMap<>();
      Set<String> invalidNums=new HashSet<>();
      var nums=numbering.getElementsByTagNameNS(W,"num");
      for(int i=0;i<nums.getLength();i++) {
        Element num=(Element)nums.item(i);
        String numId=num.getAttributeNS(W,"numId");
        if(numId.isBlank() || result.containsKey(numId) || invalidNums.contains(numId)) {
          invalidNums.add(numId);result.remove(numId);continue;
        }
        String abstractId=value(directChild(num,"abstractNumId"));
        Level level=abstractLevels.get(abstractId);
        boolean supported=abstractId!=null && !invalidAbstracts.contains(abstractId) && level!=null;
        List<Element> overrides=directChildren(num,"lvlOverride");
        if(!overrides.isEmpty()) {
          if(overrides.size()!=1 || !"0".equals(overrides.getFirst().getAttributeNS(W,"ilvl"))) supported=false;
          else {
            Element override=overrides.getFirst();
            List<Element> replacements=directChildren(override,"lvl");
            if(replacements.size()>1) {
              supported=false;
            } else if(!replacements.isEmpty()) {
              // A replacement level can override a multi-level abstract definition. Until
              // its relationship to the original counter is proven, retain REVIEW evidence.
              supported=false;
            } else {
              List<Element> startOverrides=directChildren(override,"startOverride");
              Element startOverride=startOverrides.size()==1?startOverrides.getFirst():null;
              if(startOverrides.size()>1) supported=false;
              if(startOverride!=null && level!=null) {
                Integer start=nonNegativeInt(value(startOverride));
                if(start==null || start==0) supported=false;
                else level=new Level(start,level.format(),level.text(),level.suffix(),level.supported());
              }
            }
          }
        }
        result.put(numId,new Definition(level,supported && level!=null && level.supported()));
      }
      return Map.copyOf(result);
    }

    private static Level parseLevel(Element element,boolean definitionSupported) {
      Integer ilvl=nonNegativeInt(element.getAttributeNS(W,"ilvl"));
      List<Element> starts=directChildren(element,"start");
      Integer parsedStart=starts.isEmpty()?Integer.valueOf(1):starts.size()==1
          ?nonNegativeInt(value(starts.getFirst())):null;
      int start=parsedStart==null?1:parsedStart;
      String format=value(directChild(element,"numFmt"));
      String text=value(directChild(element,"lvlText"));
      String suffix=value(directChild(element,"suff"));
      if(suffix==null || suffix.isBlank()) suffix="tab";
      boolean supported=definitionSupported && (ilvl==null || ilvl==0) && parsedStart!=null && start>0
          && "decimal".equals(format) && text!=null
          && text.matches("(?:%1|\\[%1\\])(?:[.、．)] *)? *")
          && Set.of("space","nothing","tab").contains(suffix);
      return new Level(start,format,text,suffix,supported);
    }
  }
  private static int cellLines(Element parent,String rowKey,String cellKey,int paragraph,List<Line> lines,
      Map<String,Element> anchors,HandbookDocxFormatting.Sheet formatting,
      NumberingResolver numbering,RelatedParts related,Budget budget) {
    for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling()) {
      budget.check();
      if(!(child instanceof Element e) || hidden(e)) continue;
      if(W.equals(e.getNamespaceURI()) && "p".equals(e.getLocalName())) {
        paragraph++;
        String location=cellKey+"，第 "+paragraph+" 段";
        lines.add(line(e,location,rowKey,cellKey,formatting,numbering,related));
        anchors.put(location,e);
      } else if(MC.equals(e.getNamespaceURI())) {
        lines.add(new Line("",cellKey,rowKey,cellKey,false,true,null,null,List.of(),NumberingEvidence.unknown(),false));
      } else if(W.equals(e.getNamespaceURI()) && "tbl".equals(e.getLocalName())) {
        lines.add(new Line("",cellKey,rowKey,cellKey,false,true,null,null,List.of(),NumberingEvidence.unknown(),false));
        int nestedRow=0;
        for(Element tr:children(e,"tr",budget)) {
          budget.check();nestedRow++;int nestedColumn=0;
          for(Element tc:children(tr,"tc",budget)) {
            nestedColumn++;
            String nestedCell=cellKey+"，嵌套表格第 "+nestedRow+" 行第 "+nestedColumn+" 格";
            paragraph=cellLines(tc,rowKey,nestedCell,paragraph,lines,anchors,formatting,numbering,related,budget);
          }
        }
      } else if(wrapper(e)) paragraph=cellLines(e,rowKey,cellKey,paragraph,lines,anchors,formatting,numbering,related,budget);
    }
    return paragraph;
  }
  private static Line line(Element paragraph,String location,String row,String cell,
      HandbookDocxFormatting.Sheet formatting,NumberingResolver numbering,RelatedParts related) {
    String text=text(paragraph);
    return new Line(text,location,row,cell,hasDrawing(paragraph),unresolved(paragraph),
        new SourceAddress("word/document.xml",elementPath(paragraph),0,text.length()),
        formatting.paragraph(paragraph),formatting.runs(paragraph,HandbookDocxReader::text),
        numbering.resolve(paragraph),related.hasImage(paragraph));
  }
  /** Mirrors the thesis parser: every element child contributes to the original XML path. */
  private static List<Integer> elementPath(Element target) {
    Element root=target;
    while(root.getParentNode() instanceof Element parent) root=parent;
    List<Integer> reversed=new ArrayList<>();
    Node current=target;
    while(current!=root) {
      if(!(current instanceof Element)) throw invalid("DOCX 段落无法映射到文档 XML 根节点");
      int index=0;
      for(Node sibling=current.getPreviousSibling();sibling!=null;sibling=sibling.getPreviousSibling())
        if(sibling instanceof Element) index++;
      reversed.add(index);
      current=current.getParentNode();
      if(current==null) throw invalid("DOCX 段落无法映射到文档 XML 根节点");
    }
    Collections.reverse(reversed);
    return List.copyOf(reversed);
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
