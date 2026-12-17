package cn.luwneshacha.platform.handbook;

import java.util.*;
import org.w3c.dom.*;

/** Resolves only the formatting evidence needed by handbook body rules. */
final class HandbookDocxFormatting {
  private static final String W=HandbookDocxReader.W;

  record Run(String text,String eastAsiaFont,String asciiFont,String highAnsiFont,String complexFont,
      Integer sizeHalfPoints,Integer complexSizeHalfPoints,boolean fontUnknown,boolean sizeUnknown,
      String verticalAlignment) {}
  record Paragraph(Integer firstLineChars,Integer firstLineTwips,Integer lineTwips,String lineRule,
      boolean indentUnknown,boolean lineUnknown,Integer leftIndentTwips,Integer leftIndentChars,
      Integer rightIndentTwips,Integer hangingIndentTwips,Integer hangingIndentChars,
      boolean firstLineEvidenceInvalid,boolean hangingEvidenceInvalid,boolean leftEvidenceInvalid,
      boolean lineSpacingEvidenceInvalid,String alignment,Integer outlineLevel,String paragraphStyleId,
      String paragraphStyleName) {}

  private record Value<T>(T value,boolean present,boolean invalid) {
    static <T> Value<T> absent(){return new Value<>(null,false,false);}
  }
  private record RunProperties(Value<String> eastAsia,Value<String> ascii,Value<String> highAnsi,
      Value<String> complex,Value<Integer> size,Value<Integer> complexSize,Value<String> verticalAlignment) {
    static RunProperties empty(){return new RunProperties(Value.absent(),Value.absent(),Value.absent(),
        Value.absent(),Value.absent(),Value.absent(),Value.absent());}
    RunProperties overlay(RunProperties next){return new RunProperties(merge(eastAsia,next.eastAsia),
        merge(ascii,next.ascii),merge(highAnsi,next.highAnsi),merge(complex,next.complex),
        merge(size,next.size),merge(complexSize,next.complexSize),merge(verticalAlignment,next.verticalAlignment));}
  }
  private record Pair(Value<Integer> chars,Value<Integer> twips) {
    static Pair absent(){return new Pair(Value.absent(),Value.absent());}
    Pair overlay(Pair next){return next.chars().present()||next.twips().present()?next:this;}
    Integer charsValue(){return chars().present()&&!chars().invalid()?chars().value():null;}
    Integer twipsValue(){return chars().present()?null:twips().present()&&!twips().invalid()?twips().value():null;}
    boolean invalid(){return chars().present()?chars().invalid():twips().present()&&twips().invalid();}
    boolean present(){return chars().present()||twips().present();}
  }
  private record ParagraphProperties(Pair firstLine,Pair left,Value<Integer> right,Pair hanging,
      Value<Integer> line,Value<String> lineRule,Value<String> alignment,Value<Integer> outlineLevel) {
    static ParagraphProperties empty(){return new ParagraphProperties(Pair.absent(),Pair.absent(),
        Value.absent(),Pair.absent(),Value.absent(),Value.absent(),Value.absent(),Value.absent());}
    ParagraphProperties overlay(ParagraphProperties next){return new ParagraphProperties(
        firstLine.overlay(next.firstLine),left.overlay(next.left),merge(right,next.right),
        hanging.overlay(next.hanging),merge(line,next.line),merge(lineRule,next.lineRule),
        merge(alignment,next.alignment),merge(outlineLevel,next.outlineLevel));}
  }
  private record Style(String id,String name,String type,String basedOn,RunProperties run,ParagraphProperties paragraph) {}
  private record StyleChain(List<Style> styles,boolean unresolved) {}

  static final class Sheet {
    private final Map<String,Style> styles;
    private final String defaultParagraph;
    private final String defaultCharacter;
    private final RunProperties defaultRun;
    private final ParagraphProperties defaultParagraphProperties;
    private final HandbookThemeFonts themeFonts;

    private Sheet(Map<String,Style> styles,String defaultParagraph,String defaultCharacter,
        RunProperties defaultRun,ParagraphProperties defaultParagraphProperties,HandbookThemeFonts themeFonts) {
      this.styles=Map.copyOf(styles);this.defaultParagraph=defaultParagraph;this.defaultCharacter=defaultCharacter;
      this.defaultRun=defaultRun;this.defaultParagraphProperties=defaultParagraphProperties;
      this.themeFonts=themeFonts;
    }

    static Sheet parse(Document document) {
      return parse(document,null,null);
    }

    static Sheet parse(Document document,Document theme,Document settings) {
      HandbookThemeFonts themeFonts=HandbookThemeFonts.parse(theme,settings);
      if(document==null) return new Sheet(Map.of(),null,null,RunProperties.empty(),ParagraphProperties.empty(),themeFonts);
      Element root=document.getDocumentElement();
      Map<String,Style> styles=new HashMap<>();
      String defaultParagraph=null,defaultCharacter=null;
      for(Element element:directChildren(root,"style")) {
        String id=attribute(element,"styleId"),type=attribute(element,"type");
        if(id==null || type==null) continue;
        Element basedOn=child(element,"basedOn");
        String parent=basedOn==null?null:attribute(basedOn,"val");
        styles.put(id,new Style(id,string(child(element,"name"),"val").value(),type,parent,runProperties(child(element,"rPr"),themeFonts),
            paragraphProperties(child(element,"pPr"))));
        if(on(attribute(element,"default"))) {
          if("paragraph".equals(type)) defaultParagraph=id;
          if("character".equals(type)) defaultCharacter=id;
        }
      }
      Element docDefaults=child(root,"docDefaults");
      Element runDefault=child(child(docDefaults,"rPrDefault"),"rPr");
      Element paragraphDefault=child(child(docDefaults,"pPrDefault"),"pPr");
      return new Sheet(styles,defaultParagraph,defaultCharacter,runProperties(runDefault,themeFonts),
          paragraphProperties(paragraphDefault),themeFonts);
    }

    Paragraph paragraph(Element element) {
      Element pPr=child(element,"pPr");
      Element pStyle=child(pPr,"pStyle");
      String styleId=pStyle==null?defaultParagraph:attribute(pStyle,"val");
      String styleName=styleId==null?null:Optional.ofNullable(styles.get(styleId)).map(Style::name).orElse(null);
      ParagraphProperties properties=defaultParagraphProperties;
      StyleChain chain=chain(styleId,"paragraph");
      for(Style style:chain.styles()) properties=properties.overlay(style.paragraph());
      properties=properties.overlay(paragraphProperties(pPr));
      Value<Integer> line=properties.line();
      String lineRule=properties.lineRule().value();
      // Match the thesis parser: an intact chain without w:line uses Word's default single spacing.
      Integer lineTwips=line.present()?line.value():chain.unresolved()?null:240;
      boolean lineUnknown=line.invalid() || properties.lineRule().invalid() ||
          chain.unresolved() && !line.present();
      boolean indentUnknown=chain.unresolved()&&!properties.firstLine().present();
      Pair firstLine=properties.firstLine(),left=properties.left(),hanging=properties.hanging();
      Integer firstLineChars=firstLine.charsValue(),firstLineTwips=firstLine.twipsValue();
      Integer hangingChars=hanging.charsValue(),hangingTwips=hanging.twipsValue();
      boolean conflictingFirstLineEvidence=firstLine.chars().present()&&hanging.chars().present()
          ? firstLineChars!=null&&firstLineChars>0&&hangingChars!=null&&hangingChars>0
          : !firstLine.chars().present()&&!hanging.chars().present()
              && firstLine.twipsValue()!=null&&firstLine.twipsValue()>0
              &&hanging.twipsValue()!=null&&hanging.twipsValue()>0;
      boolean firstLineInvalid=conflictingFirstLineEvidence||firstLine.invalid();
      boolean hangingInvalid=conflictingFirstLineEvidence||hanging.invalid();
      boolean leftInvalid=left.invalid();
      boolean lineInvalid=line.invalid()||properties.lineRule().invalid();
      return new Paragraph(firstLineChars,firstLineTwips,lineTwips,lineRule,indentUnknown,lineUnknown,
          left.twipsValue(),left.charsValue(),known(properties.right()),hangingTwips,hangingChars,
          firstLineInvalid,hangingInvalid,leftInvalid,lineInvalid,known(properties.alignment()),
          known(properties.outlineLevel()),styleId,styleName);
    }

    List<Run> runs(Element paragraph,java.util.function.Function<Element,String> visibleText) {
      List<Run> result=new ArrayList<>();
      Element pPr=child(paragraph,"pPr"),pStyle=child(pPr,"pStyle");
      String paragraphStyle=pStyle==null?defaultParagraph:attribute(pStyle,"val");
      collectRuns(paragraph,paragraphStyle,visibleText,result);
      return List.copyOf(result);
    }

    private void collectRuns(Element element,String paragraphStyle,
        java.util.function.Function<Element,String> visibleText,List<Run> result) {
      if(hidden(element) || alternate(element)) return;
      if(W.equals(element.getNamespaceURI()) && "r".equals(element.getLocalName())) {
        String text=visibleText.apply(element);
        if(!text.isEmpty()) result.add(run(text,paragraphStyle,element));
        return;
      }
      for(Node node=element.getFirstChild();node!=null;node=node.getNextSibling())
        if(node instanceof Element child) collectRuns(child,paragraphStyle,visibleText,result);
    }

    private Run run(String text,String paragraphStyle,Element element) {
      RunProperties properties=defaultRun;
      StyleChain paragraphChain=chain(paragraphStyle,"paragraph");
      for(Style style:paragraphChain.styles()) properties=properties.overlay(style.run());
      Element rPr=child(element,"rPr"),rStyle=child(rPr,"rStyle");
      String characterStyle=rStyle==null?defaultCharacter:attribute(rStyle,"val");
      StyleChain characterChain=chain(characterStyle,"character");
      for(Style style:characterChain.styles()) properties=properties.overlay(style.run());
      RunProperties direct=runProperties(rPr,themeFonts);
      properties=properties.overlay(direct);
      boolean unresolvedChain=paragraphChain.unresolved() || characterChain.unresolved();
      return new Run(text,known(properties.eastAsia()),known(properties.ascii()),known(properties.highAnsi()),
          known(properties.complex()),known(properties.size()),known(properties.complexSize()),
          unresolvedChain && !hasAnyFont(direct),unresolvedChain && !direct.size().present() && !direct.complexSize().present(),
          known(properties.verticalAlignment()));
    }

    private StyleChain chain(String id,String expectedType) {
      if(id==null || id.isBlank()) return new StyleChain(List.of(),false);
      List<Style> result=new ArrayList<>();Set<String> seen=new HashSet<>();
      String current=id;
      boolean unresolved=false;
      while(current!=null && !current.isBlank()) {
        if(!seen.add(current)) {unresolved=true;break;}
        Style style=styles.get(current);
        if(style==null || !expectedType.equals(style.type())) {unresolved=true;break;}
        result.add(style);current=style.basedOn();
      }
      Collections.reverse(result);
      return new StyleChain(List.copyOf(result),unresolved);
    }
  }

  private static RunProperties runProperties(Element element,HandbookThemeFonts themeFonts) {
    if(element==null) return RunProperties.empty();
    Element fonts=child(element,"rFonts"),size=child(element,"sz"),complexSize=child(element,"szCs"),
        verticalAlignment=child(element,"vertAlign");
    return new RunProperties(font(fonts,"eastAsia","eastAsiaTheme",themeFonts),font(fonts,"ascii","asciiTheme",themeFonts),
        font(fonts,"hAnsi","hAnsiTheme",themeFonts),font(fonts,"cs","cstheme",themeFonts),integer(size,"val"),
        integer(complexSize,"val"),string(verticalAlignment,"val"));
  }

  private static ParagraphProperties paragraphProperties(Element element) {
    if(element==null) return ParagraphProperties.empty();
    Element indent=child(element,"ind"),spacing=child(element,"spacing");
    Element alignment=child(element,"jc");
    return new ParagraphProperties(new Pair(integer(indent,"firstLineChars"),integer(indent,"firstLine")),
        new Pair(integer(indent,"leftChars"),integer(indent,"left")),integer(indent,"right"),
        new Pair(integer(indent,"hangingChars"),integer(indent,"hanging")),
        integer(spacing,"line"),string(spacing,"lineRule"),string(alignment,"val"),integer(child(element,"outlineLvl"),"val"));
  }

  private static Value<String> font(Element fonts,String explicit,String theme,HandbookThemeFonts themeFonts) {
    if(fonts==null) return Value.absent();
    if(hasAttribute(fonts,theme)) return new Value<>(themeFonts.resolve(attribute(fonts,theme)),true,false);
    if(hasAttribute(fonts,explicit)) return string(fonts,explicit);
    return Value.absent();
  }

  private static Value<String> string(Element element,String name) {
    if(element==null || !hasAttribute(element,name)) return Value.absent();
    String value=attribute(element,name);
    return new Value<>(value==null || value.isBlank()?null:value,true,value==null || value.isBlank());
  }

  private static Value<Integer> integer(Element element,String name) {
    if(element==null || !hasAttribute(element,name)) return Value.absent();
    try {
      String raw=attribute(element,name);
      if(raw==null || !raw.trim().matches("[+-]?\\d+")) return new Value<>(null,true,true);
      return new Value<>(Integer.valueOf(raw.trim()),true,false);
    } catch(NumberFormatException invalid) {return new Value<>(null,true,true);}
  }

  private static <T> Value<T> merge(Value<T> current,Value<T> next) {return next.present()?next:current;}
  private static <T> T known(Value<T> value) {return value.present()&&!value.invalid()?value.value():null;}
  private static boolean hasAnyFont(RunProperties properties) {
    return properties.eastAsia().present() || properties.ascii().present() || properties.highAnsi().present() ||
        properties.complex().present();
  }
  private static boolean on(String value) {return value!=null && Set.of("1","true","on").contains(value.toLowerCase(Locale.ROOT));}
  private static boolean hidden(Element element) {return W.equals(element.getNamespaceURI()) && Set.of("del","moveFrom").contains(element.getLocalName());}
  private static boolean alternate(Element element) {return "http://schemas.openxmlformats.org/markup-compatibility/2006".equals(element.getNamespaceURI()) && "AlternateContent".equals(element.getLocalName());}
  private static List<Element> directChildren(Element parent,String name) {
    List<Element> result=new ArrayList<>();
    if(parent==null) return result;
    for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling())
      if(node instanceof Element element && W.equals(element.getNamespaceURI()) && name.equals(element.getLocalName())) result.add(element);
    return result;
  }
  private static Element child(Element parent,String name) {
    if(parent==null) return null;
    for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling())
      if(node instanceof Element element && W.equals(element.getNamespaceURI()) && name.equals(element.getLocalName())) return element;
    return null;
  }
  private static boolean hasAttribute(Element element,String name) {return element.hasAttributeNS(W,name);}
  private static String attribute(Element element,String name) {return element.hasAttributeNS(W,name)?element.getAttributeNS(W,name):null;}
}
