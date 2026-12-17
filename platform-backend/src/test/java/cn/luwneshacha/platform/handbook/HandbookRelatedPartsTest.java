package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandbookRelatedPartsTest {
  private static final String R="http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
  private static final String THEME_TYPE="application/vnd.openxmlformats-officedocument.theme+xml";
  private static final String SETTINGS_TYPE="application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml";
  private static final String THEME="<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><a:themeElements><a:fontScheme name=\"test\"><a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/><a:font script=\"Hans\" typeface=\"宋体\"/></a:minorFont></a:fontScheme></a:themeElements></a:theme>";
  private static final String SETTINGS="<w:settings xmlns:w=\""+HandbookDocxReader.W+"\"><w:themeFontLang w:val=\"en-US\" w:eastAsia=\"zh-CN\"/></w:settings>";
  @TempDir Path directory;

  @Test void resolvesThemeAndLanguageFromTheirInternalRelationships() throws Exception {
    var line=read(rel("t","theme","themes/custom.xml","")+rel("s","settings","config/language.xml",""),
        override("/word/themes/custom.xml",THEME_TYPE)+override("/word/config/language.xml",SETTINGS_TYPE),
        Map.of("word/themes/custom.xml",THEME,"word/config/language.xml",SETTINGS));
    assertEquals("Calibri",line.runs().getFirst().asciiFont());
    assertEquals("宋体",line.runs().getFirst().eastAsiaFont());
  }

  @Test void unrelatedThemeFilesCannotProvideFormattingEvidence() throws Exception {
    assertNull(read("",override("/word/theme/theme1.xml",THEME_TYPE),
        Map.of("word/theme/theme1.xml",THEME)).runs().getFirst().asciiFont());
  }

  @Test void unsafeExternalMissingOrMistypedThemeCannotProvideFormattingEvidence() throws Exception {
    for(String target:new String[]{"../../outside.xml","https://example.invalid/theme.xml","themes/missing.xml"})
      assertNull(read(rel("t","theme",target,""),override("/word/themes/custom.xml",THEME_TYPE),
          Map.of("word/themes/custom.xml",THEME)).runs().getFirst().asciiFont(),target);
    assertNull(read(rel("t","theme","themes/custom.xml","External"),
        override("/word/themes/custom.xml",THEME_TYPE),Map.of("word/themes/custom.xml",THEME))
        .runs().getFirst().asciiFont());
    assertNull(read(rel("t","theme","themes/custom.xml",""),
        override("/word/themes/custom.xml","application/xml"),Map.of("word/themes/custom.xml",THEME))
        .runs().getFirst().asciiFont());
  }

  @Test void duplicateThemeRelationshipsCannotChooseAnArbitraryTheme() throws Exception {
    assertNull(read(rel("t1","theme","themes/custom.xml","")+rel("t2","theme","themes/custom.xml",""),
        override("/word/themes/custom.xml",THEME_TYPE),Map.of("word/themes/custom.xml",THEME))
        .runs().getFirst().asciiFont());
    assertNull(read(rel("t","theme","themes/custom.xml","")+rel("t","hyperlink","other.xml",""),
        override("/word/themes/custom.xml",THEME_TYPE),Map.of("word/themes/custom.xml",THEME))
        .runs().getFirst().asciiFont());
  }

  @Test void nestedRelationshipsCannotProvideThemeEvidence() throws Exception {
    assertNull(read("<Relationships>"+rel("t","theme","themes/custom.xml","")+"</Relationships>",
        override("/word/themes/custom.xml",THEME_TYPE),Map.of("word/themes/custom.xml",THEME))
        .runs().getFirst().asciiFont());
  }

  @Test void embeddedImagesRequireUniqueInternalRelationsAndNonemptyImageParts() throws Exception {
    String image="<w:r><w:drawing><a:blip xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\""+R.substring(0,R.length()-1)+"\" r:embed=\"img\"/></w:drawing></w:r>";
    String type=override("/word/media/signature.svg","image/svg+xml");
    String relation=rel("img","image","media/signature.svg","");
    Map<String,String> valid=Map.of("word/media/signature.svg","<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\"/>");
    assertTrue(read(image,relation,type,valid).embeddedImage());
    assertFalse(read(image,relation,type,Map.of()).embeddedImage());
    assertFalse(read(image,relation,type,Map.of("word/media/signature.svg","")).embeddedImage());
    assertFalse(read(image,relation,override("/word/media/signature.svg","application/xml"),valid).embeddedImage());
    assertFalse(read(image,rel("img","hyperlink","media/signature.svg",""),type,valid).embeddedImage());
    assertFalse(read(image,rel("img","image","media/signature.svg","External"),type,valid).embeddedImage());
    assertFalse(read(image,relation+relation,type,valid).embeddedImage());
    assertFalse(read(image,rel("img","image","../../signature.svg",""),type,valid).embeddedImage());
    assertFalse(read(image,relation,"<x:Override xmlns:x=\"urn:invalid\" PartName=\"/word/media/signature.svg\" ContentType=\"image/svg+xml\"/>",valid).embeddedImage());
    assertFalse(read(image,relation,"<Container>"+type+"</Container>",valid).embeddedImage());
    assertFalse(read(image.replace("<w:drawing>","").replace("</w:drawing>",""),relation,type,valid).embeddedImage());
  }

  private HandbookDocxReader.Line read(String relationships,String contentTypes,Map<String,String> parts) throws Exception {
    return read("<w:r><w:t>中文 English</w:t></w:r>",relationships,contentTypes,parts);
  }
  private HandbookDocxReader.Line read(String paragraph,String relationships,String contentTypes,Map<String,String> parts) throws Exception {
    Path path=Files.createTempFile(directory,"related-parts-",".docx");
    try(var zip=new ZipOutputStream(Files.newOutputStream(path))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"+
          override("/word/document.xml","application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml")+contentTypes+"</Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+
          rel("main","officeDocument","word/document.xml","")+"</Relationships>");
      entry(zip,"word/_rels/document.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+relationships+"</Relationships>");
      entry(zip,"word/styles.xml","<w:styles xmlns:w=\""+HandbookDocxReader.W+"\"><w:style w:type=\"paragraph\" w:styleId=\"Normal\" w:default=\"1\"><w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\" w:hAnsiTheme=\"minorHAnsi\" w:eastAsiaTheme=\"minorEastAsia\"/></w:rPr></w:style></w:styles>");
      entry(zip,"word/document.xml","<w:document xmlns:w=\""+HandbookDocxReader.W+"\"><w:body><w:p>"+paragraph+"</w:p></w:body></w:document>");
      for(var part:parts.entrySet()) entry(zip,part.getKey(),part.getValue());
    }
    return new HandbookDocxReader().read(path).getFirst().lines().getFirst();
  }
  private static String rel(String id,String type,String target,String mode) {
    return "<Relationship Id=\""+id+"\" Type=\""+R+type+"\" Target=\""+target+"\" TargetMode=\""+mode+"\"/>";
  }
  private static String override(String path,String type) {return "<Override PartName=\""+path+"\" ContentType=\""+type+"\"/>";}
  private static void entry(ZipOutputStream zip,String name,String text) throws Exception {
    zip.putNextEntry(new ZipEntry(name));zip.write(text.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
  }
}
