package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookInspectorTest.*;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.List;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandbookSpacingEvidenceTest {
  @TempDir Path directory;
  private static final String TEXT="开展系统设计";
  private static final String NO_LINE_STYLES=defaultStyles()
      .replace("<w:spacing w:line=\"360\" w:lineRule=\"auto\"/>","");

  @Test void completeStyleChainWithoutLineSpacingUsesWordDefaultSingle() throws Exception {
    Path file=docx("",NO_LINE_STYLES,"");

    assertKnownLine(file,240,null);
    assertLineIssue(file,HandbookResult.RuleStatus.FAIL);
  }

  @Test void spacingBeforeAndDocumentGridDoNotReplaceWordDefaultSingle() throws Exception {
    String normal="<w:style w:type=\"paragraph\" w:styleId=\"a\" w:default=\"1\"><w:name w:val=\"Normal\"/></w:style>";
    String styles=NO_LINE_STYLES.replace("</w:styles>",normal+"</w:styles>");
    Path file=docx("<w:spacing w:before=\"160\"/>",styles,
        "<w:sectPr><w:docGrid w:type=\"lines\" w:linePitch=\"312\"/></w:sectPr>");

    assertKnownLine(file,240,null);
    assertLineIssue(file,HandbookResult.RuleStatus.FAIL);
  }

  @Test void explicitRequiredSpacingStillPassesTheSharedThesisRule() throws Exception {
    Path file=docx("<w:spacing w:line=\"360\" w:lineRule=\"auto\"/>",NO_LINE_STYLES,"");

    assertKnownLine(file,360,"auto");
    assertNoLineIssue(file);
  }

  @Test void docDefaultsAndStyleSpacingRemainInheritedPerAttribute() throws Exception {
    String styles=defaultStyles().replace("</w:styles>",
        "<w:style w:type=\"paragraph\" w:styleId=\"Base\"><w:pPr>"+
        "<w:spacing w:line=\"480\"/></w:pPr></w:style>"+
        "<w:style w:type=\"paragraph\" w:styleId=\"Body\"><w:basedOn w:val=\"Base\"/></w:style></w:styles>");
    Path inherited=docx("<w:pStyle w:val=\"Body\"/><w:spacing w:before=\"160\"/>",styles,"");
    Path overridden=docx("<w:pStyle w:val=\"Body\"/><w:spacing w:line=\"360\"/>",styles,"");
    Path defaults=docx("<w:spacing w:before=\"160\"/>",defaultStyles(),"");

    assertKnownLine(inherited,480,"auto");
    assertLineIssue(inherited,HandbookResult.RuleStatus.FAIL);
    assertKnownLine(overridden,360,"auto");
    assertNoLineIssue(overridden);
    assertKnownLine(defaults,360,"auto");
    assertNoLineIssue(defaults);
  }

  @Test void missingAndCyclicStyleChainsDoNotInventADefaultLineSpacing() throws Exception {
    String cyclic=NO_LINE_STYLES.replace("</w:styles>",
        "<w:style w:type=\"paragraph\" w:styleId=\"Cycle\"><w:basedOn w:val=\"Cycle\"/></w:style></w:styles>");
    for(String style:List.of("Missing","Cycle")) {
      Path file=docx("<w:pStyle w:val=\""+style+"\"/>",cyclic,"");
      var formatting=line(file).formatting();

      assertNull(formatting.lineTwips(),style);
      assertTrue(formatting.lineUnknown(),style);
      assertFalse(formatting.lineSpacingEvidenceInvalid(),style);
      assertLineIssue(file,HandbookResult.RuleStatus.REVIEW);
    }
  }

  @Test void directSpacingCanResolveAnIncompleteStyleChain() throws Exception {
    Path file=docx("<w:pStyle w:val=\"Missing\"/><w:spacing w:line=\"360\" w:lineRule=\"auto\"/>",NO_LINE_STYLES,"");

    assertKnownLine(file,360,"auto");
    assertNoLineIssue(file);
  }

  @Test void invalidOrNonAutomaticSpacingCannotBeHiddenByWordDefaultSingle() throws Exception {
    for(String spacing:List.of("<w:spacing w:line=\"broken\"/>",
        "<w:spacing w:line=\"360\" w:lineRule=\"\"/>")) {
      Path file=docx(spacing,NO_LINE_STYLES,"");

      assertTrue(line(file).formatting().lineSpacingEvidenceInvalid(),spacing);
      assertLineIssue(file,HandbookResult.RuleStatus.FAIL);
    }
    Path fixed=docx("<w:spacing w:line=\"360\" w:lineRule=\"exact\"/>",NO_LINE_STYLES,"");
    assertKnownLine(fixed,360,"exact");
    assertLineIssue(fixed,HandbookResult.RuleStatus.FAIL);
  }

  private void assertKnownLine(Path file,int twips,String rule) {
    var formatting=line(file).formatting();
    assertEquals(twips,formatting.lineTwips());
    assertEquals(rule,formatting.lineRule());
    assertFalse(formatting.lineUnknown());
    assertFalse(formatting.lineSpacingEvidenceInvalid());
  }

  private void assertLineIssue(Path file,HandbookResult.RuleStatus status) {
    String location=line(file).location();
    var issues=new HandbookInspector().inspect(file).materials().getFirst().issues().stream()
        .filter(issue->issue.location().equals(location)&&issue.message().contains("行距")).toList();
    assertEquals(1,issues.size(),issues.toString());
    assertEquals(status,issues.getFirst().status(),issues.toString());
  }

  private void assertNoLineIssue(Path file) {
    String location=line(file).location();
    assertTrue(new HandbookInspector().inspect(file).materials().getFirst().issues().stream()
        .noneMatch(issue->issue.location().equals(location)&&issue.message().contains("行距")));
  }

  private HandbookDocxReader.Line line(Path file) {
    return new HandbookDocxReader().read(file).stream().flatMap(block->block.lines().stream())
        .filter(line->TEXT.equals(line.text())).findFirst().orElseThrow();
  }

  private Path docx(String properties,String styles,String sectionProperties) throws Exception {
    Path file=Files.createTempFile(directory,"spacing-evidence-",".docx");
    String body=task("A").replace(p(TEXT),"<w:p><w:pPr>"+properties+"</w:pPr><w:r><w:t>"+TEXT+
        "</w:t></w:r></w:p>")+proposal("A")+sectionProperties;
    try(var zip=new ZipOutputStream(Files.newOutputStream(file))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"+
          "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"+
          "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+
          "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      entry(zip,"word/document.xml","<w:document xmlns:w=\""+HandbookDocxReader.W+"\"><w:body>"+
          body+"</w:body></w:document>");
      entry(zip,"word/styles.xml",styles);
    }
    return file;
  }
}
