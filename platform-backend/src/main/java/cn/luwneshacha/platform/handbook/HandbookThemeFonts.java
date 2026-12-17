package cn.luwneshacha.platform.handbook;

import java.util.*;
import org.w3c.dom.*;

/** Resolves theme font names from already validated, package-local XML evidence. */
final class HandbookThemeFonts {
  private static final String A="http://schemas.openxmlformats.org/drawingml/2006/main";
  private static final String W=HandbookDocxReader.W;
  private record Collection(String latin,String eastAsia,String complex,Map<String,String> scripts) {}
  private final Collection major;
  private final Collection minor;
  private final String eastAsiaLanguage;
  private final String bidiLanguage;

  private HandbookThemeFonts(Collection major,Collection minor,String eastAsiaLanguage,String bidiLanguage) {
    this.major=major;this.minor=minor;this.eastAsiaLanguage=eastAsiaLanguage;this.bidiLanguage=bidiLanguage;
  }

  static HandbookThemeFonts parse(Document theme,Document settings) {
    Element themeRoot=theme==null?null:theme.getDocumentElement();
    Element scheme=element(themeRoot,A,"theme")
        ?child(child(themeRoot,A,"themeElements"),A,"fontScheme"):null;
    Element settingsRoot=settings==null?null:settings.getDocumentElement();
    Element language=element(settingsRoot,W,"settings")?child(settingsRoot,W,"themeFontLang"):null;
    return new HandbookThemeFonts(collection(child(scheme,A,"majorFont")),collection(child(scheme,A,"minorFont")),
        attribute(language,W,"eastAsia"),attribute(language,W,"bidi"));
  }

  String resolve(String reference) {
    if(reference==null) return null;
    Collection collection;
    String slot;
    if(reference.startsWith("major")) {collection=major;slot=reference.substring(5);}
    else if(reference.startsWith("minor")) {collection=minor;slot=reference.substring(5);}
    else return null;
    if(collection==null) return null;
    return switch(slot) {
      case "Ascii","HAnsi" -> collection.latin();
      case "EastAsia" -> collection.eastAsia()!=null?collection.eastAsia():collection.scripts().get(script(eastAsiaLanguage));
      case "Bidi" -> collection.complex()!=null?collection.complex():collection.scripts().get(script(bidiLanguage));
      default -> null;
    };
  }

  private static Collection collection(Element element) {
    if(element==null) return null;
    Map<String,String> scripts=new HashMap<>();Set<String> conflicting=new HashSet<>();
    for(Node node=element.getFirstChild();node!=null;node=node.getNextSibling()) {
      if(!(node instanceof Element font) || !element(font,A,"font")) continue;
      String script=attribute(font,null,"script"),typeface=attribute(font,null,"typeface");
      if(script==null || typeface==null) continue;
      String previous=scripts.putIfAbsent(script,typeface);
      if(previous!=null && !previous.equals(typeface)) conflicting.add(script);
    }
    conflicting.forEach(scripts::remove);
    return new Collection(typeface(child(element,A,"latin")),typeface(child(element,A,"ea")),
        typeface(child(element,A,"cs")),Map.copyOf(scripts));
  }

  private static String script(String language) {
    if(language==null) return "";
    Locale locale;
    try {locale=new Locale.Builder().setLanguageTag(language).build();}
    catch(IllformedLocaleException invalid) {return "";}
    String explicit=locale.getScript();
    if(!explicit.isEmpty()) return switch(explicit) {case "Kore" -> "Hang";case "Hrkt" -> "Jpan";default -> explicit;};
    return switch(locale.getLanguage()) {
      case "zh" -> switch(locale.getCountry()) {case "CN","SG" -> "Hans";case "TW","HK","MO" -> "Hant";default -> "";};
      case "ja" -> "Jpan";
      case "ko" -> "Hang";
      case "ar","fa","ur" -> "Arab";
      case "he","yi" -> "Hebr";
      default -> "";
    };
  }

  private static String typeface(Element element) {return attribute(element,null,"typeface");}
  private static String attribute(Element element,String namespace,String name) {
    if(element==null || !element.hasAttributeNS(namespace,name)) return null;
    String value=element.getAttributeNS(namespace,name);
    return value.isBlank()?null:value;
  }
  private static boolean element(Element element,String namespace,String name) {
    return element!=null && namespace.equals(element.getNamespaceURI()) && name.equals(element.getLocalName());
  }
  private static Element child(Element parent,String namespace,String name) {
    Element found=null;
    if(parent==null) return null;
    for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling()) {
      if(node instanceof Element candidate && element(candidate,namespace,name)) {
        if(found!=null) return null;
        found=candidate;
      }
    }
    return found;
  }
}
