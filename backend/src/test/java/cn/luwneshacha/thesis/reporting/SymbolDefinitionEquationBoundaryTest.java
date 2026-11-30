package cn.luwneshacha.thesis.reporting;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.Docx4jDocumentParser;
import cn.luwneshacha.thesis.document.DocxReader;
import cn.luwneshacha.thesis.document.EquationModel;
import cn.luwneshacha.thesis.rules.Judgement;
import cn.luwneshacha.thesis.rules.RuleEngine;
import cn.luwneshacha.thesis.rules.RuleRun;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;
import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

class SymbolDefinitionEquationBoundaryTest {
  private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  private static final String M = "http://schemas.openxmlformats.org/officeDocument/2006/math";
  @TempDir Path temp;

  @Test
  void annotatesOnlyTheIndependentMissingNumberAndPreservesSymbolObjectsAndTables() throws Exception {
    Path source = fixture();
    byte[] originalBytes = Files.readAllBytes(source);
    var raw = new DocxReader().read(source);
    var parsed = new Docx4jDocumentParser().parse(raw);

    assertEquals(5, parsed.equations().size(), "Symbol labels remain real parsed OMML objects");
    assertEquals(List.of("N", "d i", "ℝ"), parsed.equations().stream()
        .filter(equation -> !equation.standalone()).map(EquationModel::summary).toList());
    var independent = parsed.equations().get(3);
    var numberedLayout = parsed.equations().get(4);
    assertTrue(independent.standalone());
    assertTrue(numberedLayout.standalone(), "A table used to lay out a formula is still a formula");
    assertEquals("1-1", numberedLayout.number());

    var evaluation = new RuleEngine().checkWithExecution(parsed, RuleSet.schoolV1());
    var missing = evaluation.results().stream().filter(result -> "EQ-01".equals(result.ruleId())
        && result.judgement() == Judgement.FAIL
        && "EQUATION_NUMBER_MISSING".equals(result.reasonCode())).toList();
    assertEquals(List.of(independent.source()), missing.stream().map(result -> result.source()).toList());
    assertEquals(2, run(evaluation, "EQ-01").candidateCount());
    assertEquals(2, run(evaluation, "EQ-07").candidateCount());
    assertEquals(5, run(evaluation, "EQ-06").candidateCount(),
        "Removing a numbering candidate must not erase object-level checks");
    var findings = AnnotationFindings.select(evaluation.results().stream()
        .filter(result -> "EQ-01".equals(result.ruleId())).toList()).representatives();
    assertEquals(1, findings.size());
    Path output = temp.resolve("annotated-symbol-definitions.docx");

    var report = new CommentWriter().writeCopy(source, output, raw.sourceSha256(), findings);

    assertTrue(report.outputWritten(), report.items().toString());
    assertEquals(1, report.items().size());
    assertEquals(AnnotationStatus.WRITTEN, report.items().getFirst().status());
    Document document = readXml(output, "word/document.xml");
    for (String marker : List.of("commentRangeStart", "commentRangeEnd", "commentReference"))
      assertEquals(1, document.getElementsByTagNameNS(W, marker).getLength(), marker);
    Element symbolTable = (Element) document.getElementsByTagNameNS(W, "tbl").item(0);
    assertEquals(0, symbolTable.getElementsByTagNameNS(W, "commentRangeStart").getLength());
    assertEquals(0, symbolTable.getElementsByTagNameNS(W, "highlight").getLength());
    Document comments = readXml(output, "word/comments.xml");
    assertEquals(1, comments.getElementsByTagNameNS(W, "comment").getLength());
    assertTrue(comments.getDocumentElement().getTextContent().contains("公式必须编号"));
    assertTrue(bodyWithoutAnnotations(source).isEqualNode(bodyWithoutAnnotations(output)),
        "All tables, OMML, text and original properties must survive annotation");
    assertArrayEquals(originalBytes, Files.readAllBytes(source), "Never rewrite the inspected source");
  }

  private static RuleRun run(RuleEngine.Evaluation evaluation, String id) {
    return evaluation.ruleRuns().stream().filter(run -> id.equals(run.ruleId())
        && "EquationRuleModule".equals(run.moduleId())).findFirst().orElseThrow();
  }

  private Path fixture() throws Exception {
    String symbols = "<w:tbl><w:tblGrid><w:gridCol w:w=\"1800\"/>"
        + "<w:gridCol w:w=\"5400\"/></w:tblGrid><w:tr>" + wordCell("符号") + wordCell("表示含义")
        + "</w:tr><w:tr>" + mathCell(mathRun("N"), false) + wordCell("样本数量")
        + "</w:tr><w:tr>" + mathCell("<m:sSub><m:e>" + mathRun("d") + "</m:e><m:sub>"
            + mathRun("i") + "</m:sub></m:sSub>", true) + wordCell("第 i 个样本的距离")
        + "</w:tr><w:tr>" + mathCell(mathRun("ℝ"), false) + wordCell("实数集合") + "</w:tr></w:tbl>";
    String layout = "<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"nil\"/>"
        + "<w:left w:val=\"nil\"/><w:bottom w:val=\"nil\"/><w:right w:val=\"nil\"/>"
        + "<w:insideH w:val=\"nil\"/><w:insideV w:val=\"nil\"/></w:tblBorders></w:tblPr>"
        + "<w:tblGrid><w:gridCol w:w=\"6000\"/><w:gridCol w:w=\"1200\"/></w:tblGrid>"
        + "<w:tr><w:tc><w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><m:oMathPara>"
        + "<m:oMath>" + mathRun("t=3") + "</m:oMath></m:oMathPara></w:p></w:tc>"
        + "<w:tc><w:p><w:pPr><w:jc w:val=\"right\"/></w:pPr><w:r><w:t>(1-1)</w:t>"
        + "</w:r></w:p></w:tc></w:tr></w:tbl>";
    String xml = "<w:document xmlns:w=\"" + W + "\" xmlns:m=\"" + M + "\"><w:body>"
        + "<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>第一章 绪论</w:t>"
        + "</w:r></w:p><w:p><w:r><w:t>表1-1 符号说明</w:t></w:r></w:p>" + symbols
        + "<w:p><m:oMathPara><m:oMath>" + mathRun("z=2") + "</m:oMath></m:oMathPara></w:p>"
        + layout + "<w:sectPr/></w:body></w:document>";
    var pkg = WordprocessingMLPackage.createPackage();
    pkg.getMainDocumentPart().setContents((org.docx4j.wml.Document) XmlUtils.unmarshalString(xml));
    Path source = temp.resolve("symbol-definitions.docx");
    pkg.save(source.toFile());
    return source;
  }

  private static String mathRun(String text) {
    return "<m:r><w:rPr><w:rFonts w:ascii=\"Cambria Math\"/></w:rPr><m:t>" + text + "</m:t></m:r>";
  }

  private static String mathCell(String content, boolean displayed) {
    String math = "<m:oMath>" + content + "</m:oMath>";
    return "<w:tc><w:p>" + (displayed ? "<m:oMathPara>" + math + "</m:oMathPara>" : math)
        + "</w:p></w:tc>";
  }

  private static String wordCell(String text) {
    return "<w:tc><w:p><w:r><w:t>" + text + "</w:t></w:r></w:p></w:tc>";
  }

  private static Element bodyWithoutAnnotations(Path path) throws Exception {
    Document document = readXml(path, "word/document.xml");
    for (String tag : List.of("commentRangeStart", "commentRangeEnd", "highlight")) {
      var nodes = document.getElementsByTagNameNS(W, tag);
      while (nodes.getLength() > 0) nodes.item(0).getParentNode().removeChild(nodes.item(0));
    }
    var references = document.getElementsByTagNameNS(W, "commentReference");
    while (references.getLength() > 0) {
      Node run = references.item(0).getParentNode();
      run.getParentNode().removeChild(run);
    }
    return (Element) document.getElementsByTagNameNS(W, "body").item(0);
  }

  private static Document readXml(Path path, String part) throws Exception {
    var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    try (var zip = new ZipFile(path.toFile()); var input = zip.getInputStream(zip.getEntry(part))) {
      return factory.newDocumentBuilder().parse(input);
    }
  }
}
