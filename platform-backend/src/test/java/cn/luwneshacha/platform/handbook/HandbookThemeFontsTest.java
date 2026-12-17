package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import java.io.StringReader;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

class HandbookThemeFontsTest {
  private static final String W=HandbookDocxReader.W;
  private static final String A="http://schemas.openxmlformats.org/drawingml/2006/main";
  private static final String MINOR="<w:rFonts w:asciiTheme=\"minorHAnsi\" w:hAnsiTheme=\"minorHAnsi\" "+
      "w:eastAsiaTheme=\"minorEastAsia\"/>";

  @Test void unresolvedThemeAtTheSameLevelOverridesExplicitFontInThatSlot() throws Exception {
    var run=runs(HandbookDocxFormatting.Sheet.parse(styles("")),
        "<w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:asciiTheme=\"minorHAnsi\" "+
        "w:eastAsia=\"宋体\" w:eastAsiaTheme=\"minorEastAsia\"/></w:rPr>").getFirst();
    assertNull(run.asciiFont(),"同一级主题字体存在时不能将 explicit 字体冒充已解析字体");
    assertNull(run.eastAsiaFont());
  }

  @Test void directExplicitFontOverridesAnInheritedThemeSlot() throws Exception {
    var sheet=HandbookDocxFormatting.Sheet.parse(styles(
        "<w:rFonts w:asciiTheme=\"minorHAnsi\" w:eastAsiaTheme=\"minorEastAsia\"/>"));
    var run=runs(sheet,"<w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:eastAsia=\"宋体\"/></w:rPr>").getFirst();
    assertEquals("Times New Roman",run.asciiFont());
    assertEquals("宋体",run.eastAsiaFont());
  }

  @Test void resolvesChineseThemeFromTheDeclaredThemeLanguageAndSupplementalFont() throws Exception {
    var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("",""),settings("zh-CN",null));
    var run=runs(sheet,"").getFirst();
    assertEquals("Calibri",run.asciiFont());
    assertEquals("Calibri",run.highAnsiFont());
    assertEquals("宋体",run.eastAsiaFont());
  }

  @Test void themeLanguageChoosesTraditionalChineseAndJapaneseRatherThanAssumingHans() throws Exception {
    for(String[] example:new String[][]{{"zh-TW","新細明體"},{"zh-Hant-HK","新細明體"},{"ja-JP","ＭＳ 明朝"},{"ko-KR","맑은 고딕"}}) {
      var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("",""),settings(example[0],null));
      assertEquals(example[1],runs(sheet,"").getFirst().eastAsiaFont(),example[0]);
    }
  }

  @Test void explicitEastAsianAndComplexThemeTypefacesDoNotNeedALanguageFallback() throws Exception {
    var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("Theme East Asia","Theme Complex"),null);
    var run=runs(sheet,"<w:rPr><w:rFonts w:cstheme=\"minorBidi\"/></w:rPr>").getFirst();
    assertEquals("Theme East Asia",run.eastAsiaFont());
    assertEquals("Theme Complex",run.complexFont());
  }

  @Test void missingOrAmbiguousEastAsianLanguageLeavesOnlyThatSlotUnknown() throws Exception {
    for(String language:new String[]{null,"","zh","en-US","zh_XX","und"}) {
      var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("",""),settings(language,null));
      var run=runs(sheet,"").getFirst();
      assertEquals("Calibri",run.asciiFont(),String.valueOf(language));
      assertNull(run.eastAsiaFont(),String.valueOf(language));
    }
  }

  @Test void majorThemeAndDirectRunThemeUseTheirOwnFontCollection() throws Exception {
    var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("",""),settings("zh-CN",null));
    var run=runs(sheet,"<w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:asciiTheme=\"majorAscii\" "+
        "w:eastAsia=\"黑体\" w:eastAsiaTheme=\"majorEastAsia\"/></w:rPr>").getFirst();
    assertEquals("Calibri Light",run.asciiFont());
    assertEquals("宋体",run.eastAsiaFont());
    assertEquals("Calibri",run.highAnsiFont(),"未被直接属性覆盖的槽继续继承 minor 字体");
  }

  @Test void directFontStillOverridesResolvedParagraphTheme() throws Exception {
    var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("",""),settings("zh-CN",null));
    var run=runs(sheet,"<w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:eastAsia=\"仿宋\"/></w:rPr>").getFirst();
    assertEquals("Times New Roman",run.asciiFont());
    assertEquals("仿宋",run.eastAsiaFont());
  }

  @Test void characterStyleDirectFontOverridesParagraphThemeAndRunThemeOverridesCharacterStyle() throws Exception {
    Document styles=styles(MINOR);
    Element character=styles.createElementNS(W,"w:style");
    character.setAttributeNS(W,"w:type","character");character.setAttributeNS(W,"w:styleId","Character");
    Element properties=(Element)xml("<w:rPr xmlns:w=\""+W+"\"><w:rFonts w:ascii=\"Times New Roman\"/></w:rPr>")
        .getDocumentElement();
    character.appendChild(styles.importNode(properties,true));styles.getDocumentElement().appendChild(character);
    var sheet=HandbookDocxFormatting.Sheet.parse(styles,theme("",""),settings("zh-CN",null));
    assertEquals("Times New Roman",runs(sheet,"<w:rPr><w:rStyle w:val=\"Character\"/></w:rPr>").getFirst().asciiFont());
    assertEquals("Calibri Light",runs(sheet,"<w:rPr><w:rStyle w:val=\"Character\"/><w:rFonts w:asciiTheme=\"majorHAnsi\"/></w:rPr>")
        .getFirst().asciiFont());
  }

  @Test void missingThemeOrUnrecognizedThemeNameCannotFallBackToSameLevelExplicitFont() throws Exception {
    var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),null,settings("zh-CN",null));
    assertNull(runs(sheet,"").getFirst().asciiFont());
    sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("",""),settings("zh-CN",null));
    assertNull(runs(sheet,"<w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:asciiTheme=\"unexpected\"/></w:rPr>")
        .getFirst().asciiFont());
  }

  @Test void canonicalComplexThemeAttributeUsesTheDeclaredBidiLanguage() throws Exception {
    var sheet=HandbookDocxFormatting.Sheet.parse(styles("<w:rFonts w:cstheme=\"minorBidi\"/>"),
        theme("",""),settings("zh-CN","ar-SA"));
    assertEquals("Arial",runs(sheet,"").getFirst().complexFont());
    sheet=HandbookDocxFormatting.Sheet.parse(styles("<w:rFonts w:cstheme=\"minorBidi\"/>"),theme("",""),null);
    assertNull(runs(sheet,"").getFirst().complexFont());
  }

  @Test void conflictingSupplementalFontsAndMissingScriptRemainUnknown() throws Exception {
    Document theme=theme("","");
    Element minor=(Element)theme.getElementsByTagNameNS(A,"minorFont").item(0);
    Element duplicate=theme.createElementNS(A,"a:font");
    duplicate.setAttribute("script","Hans");duplicate.setAttribute("typeface","仿宋");minor.appendChild(duplicate);
    var sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme,settings("zh-CN",null));
    assertNull(runs(sheet,"").getFirst().eastAsiaFont());
    sheet=HandbookDocxFormatting.Sheet.parse(styles(MINOR),theme("",""),settings("mn-Mong",null));
    assertNull(runs(sheet,"").getFirst().eastAsiaFont());
  }

  private static Document theme(String eastAsia,String complex) throws Exception {
    String supplemental="<a:font script=\"Hans\" typeface=\"宋体\"/><a:font script=\"Hant\" typeface=\"新細明體\"/>"+
        "<a:font script=\"Jpan\" typeface=\"ＭＳ 明朝\"/><a:font script=\"Hang\" typeface=\"맑은 고딕\"/>"+
        "<a:font script=\"Arab\" typeface=\"Arial\"/>";
    return xml("<a:theme xmlns:a=\""+A+"\"><a:themeElements><a:fontScheme name=\"Test\">"+
        "<a:majorFont><a:latin typeface=\"Calibri Light\"/><a:ea typeface=\""+eastAsia+"\"/><a:cs typeface=\""+complex+"\"/>"+
        supplemental+"</a:majorFont><a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\""+eastAsia+"\"/>"+
        "<a:cs typeface=\""+complex+"\"/>"+supplemental+"</a:minorFont></a:fontScheme></a:themeElements></a:theme>");
  }

  private static Document settings(String eastAsia,String bidi) throws Exception {
    return xml("<w:settings xmlns:w=\""+W+"\"><w:themeFontLang w:val=\"en-US\""+
        (eastAsia==null?"":" w:eastAsia=\""+eastAsia+"\"")+
        (bidi==null?"":" w:bidi=\""+bidi+"\"")+"/></w:settings>");
  }

  private static List<HandbookDocxFormatting.Run> runs(HandbookDocxFormatting.Sheet sheet,String properties) throws Exception {
    Element paragraph=xml("<w:p xmlns:w=\""+W+"\"><w:r>"+properties+
        "<w:t>中文 English (2)</w:t></w:r></w:p>").getDocumentElement();
    return sheet.runs(paragraph,element->element.getTextContent());
  }

  private static Document styles(String fonts) throws Exception {
    return xml("<w:styles xmlns:w=\""+W+"\"><w:style w:type=\"paragraph\" w:styleId=\"Normal\" w:default=\"1\">"+
        "<w:rPr>"+fonts+"</w:rPr></w:style></w:styles>");
  }

  private static Document xml(String value) throws Exception {
    var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
    return factory.newDocumentBuilder().parse(new InputSource(new StringReader(value)));
  }
}
