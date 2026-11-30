package cn.luwneshacha.thesis.document;

import static org.junit.jupiter.api.Assertions.*;
import cn.luwneshacha.thesis.rules.RuleEngine;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class TableParserTest {
  @Test
  void internalCellEvidenceDoesNotLeakIntoReportJson() throws Exception {
    String xml = "<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>说明</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";
    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(table);

    assertFalse(json.contains("cellEvidence"));
    assertTrue(json.contains("headerTexts"));
  }

  @Test
  void preservesCellPathAndProvenDescriptionHeaderForEquationClassification() {
    String xml = "<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>属性</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>说明</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>温度</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>实际温度 = t1/10</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);
    var explanation = table.cellEvidence().stream()
        .filter(cell -> cell.rowIndex() == 1 && "说明".equals(cell.columnHeader()))
        .findFirst().orElseThrow();

    assertEquals(List.of(0, 0, 1, 1), explanation.source().elementPath());
    assertEquals(1, explanation.paragraphCount());
    assertFalse(explanation.fullWidth());
  }

  @Test
  void mergedDataRowDoesNotBorrowAColumnHeader() {
    String xml = "<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>"
        + "<w:tbl><w:tblGrid><w:gridCol w:w='1000'/><w:gridCol w:w='1000'/></w:tblGrid>"
        + "<w:tr><w:tc><w:p><w:r><w:t>属性</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>说明</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:gridSpan w:val='2'/></w:tcPr>"
        + "<w:p><w:r><w:t>x=a+b</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);
    var merged = table.cellEvidence().stream().filter(cell -> cell.rowIndex() == 1)
        .findFirst().orElseThrow();

    assertTrue(merged.fullWidth());
    assertNull(merged.columnHeader());
  }

  @Test
  void usesOnlyTheFirstSupportedTableBranchAtItsOriginalPath() {
    String row = "<w:tr><w:tc><w:p><w:r><w:t>%s</w:t></w:r></w:p></w:tc></w:tr>";
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
        + "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"><w:body>"
        + "<mc:AlternateContent><mc:Choice Requires=\"w\"><w:tbl>" + row.formatted("first")
        + "</w:tbl></mc:Choice><mc:Choice Requires=\"w\"><w:tbl>" + row.formatted("second")
        + "</w:tbl></mc:Choice><mc:Fallback><w:tbl>" + row.formatted("fallback")
        + "</w:tbl></mc:Fallback></mc:AlternateContent></w:body></w:document>";

    var inventory = new TableParser().parseInventory(xml.getBytes(StandardCharsets.UTF_8), null, null);

    assertTrue(inventory.complete());
    assertEquals(1, inventory.tables().size());
    assertEquals(List.of("first"), inventory.tables().get(0).headerTexts());
    assertEquals(List.of(0, 0, 0, 0), inventory.tables().get(0).source().elementPath());
  }

  @Test
  void unknownTableBranchCannotMakeInventoryCompleteByEqualRawAndModeledCounts() {
    String row = "<w:tr><w:tc><w:p><w:r><w:t>fallback</w:t></w:r></w:p></w:tc></w:tr>";
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
        + "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" "
        + "xmlns:future=\"urn:example:future-office\"><w:body>"
        + "<mc:AlternateContent><mc:Choice Requires=\"future\"><w:tbl>" + row
        + "</w:tbl></mc:Choice><mc:Fallback><w:tbl>" + row
        + "</w:tbl></mc:Fallback></mc:AlternateContent></w:body></w:document>";

    var inventory = new TableParser().parseInventory(xml.getBytes(StandardCharsets.UTF_8), null, null);

    assertTrue(inventory.tables().isEmpty());
    assertFalse(inventory.complete());
  }

  @Test
  void deletedAndFormerTableBranchesDoNotBecomeVisibleTables() {
    String row = "<w:tr><w:tc><w:p><w:r><w:t>%s</w:t></w:r></w:p></w:tc></w:tr>";
    String alternate = "<mc:AlternateContent><mc:Choice Requires=\"w\"><w:tbl>"
        + row.formatted("deleted choice") + "</w:tbl></mc:Choice>"
        + "<mc:Fallback><w:tbl>" + row.formatted("deleted fallback")
        + "</w:tbl></mc:Fallback></mc:AlternateContent>";
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
        + "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"><w:body>"
        + "<w:tbl>" + row.formatted("visible") + "</w:tbl>"
        + "<w:del>" + alternate + "</w:del><w:moveFrom>" + alternate + "</w:moveFrom>"
        + "<w:p><w:pPr><w:pPrChange>" + alternate + "</w:pPrChange></w:pPr></w:p>"
        + "</w:body></w:document>";

    var inventory = new TableParser().parseInventory(xml.getBytes(StandardCharsets.UTF_8), null, null);

    assertTrue(inventory.complete());
    assertEquals(1, inventory.tables().size());
    assertEquals(List.of("visible"), inventory.tables().get(0).headerTexts());
  }

  @Test
  void deletedAlternateRowsDoNotChangeVisibleTableGeometry() {
    String row = "<w:tr><w:tc><w:p><w:r><w:t>%s</w:t></w:r></w:p></w:tc></w:tr>";
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
        + "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"><w:body>"
        + "<w:tbl>" + row.formatted("visible")
        + "<w:del><mc:AlternateContent><mc:Choice Requires=\"w\">" + row.formatted("old choice")
        + "</mc:Choice><mc:Fallback>" + row.formatted("old fallback")
        + "</mc:Fallback></mc:AlternateContent></w:del></w:tbl></w:body></w:document>";

    var inventory = new TableParser().parseInventory(xml.getBytes(StandardCharsets.UTF_8), null, null);

    assertTrue(inventory.complete());
    assertEquals(1, inventory.tables().size());
    assertEquals(1, inventory.tables().get(0).rows());
    assertEquals(List.of("visible"), inventory.tables().get(0).headerTexts());
  }

  @Test
  void reconcilesRawTableNodesAndDistinguishesFlowPositions() {
    String cell = "<w:tr><w:tc><w:p/></w:tc></w:tr>";
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl>" + cell + "</w:tbl>"
        + "<w:tbl><w:tblPr><w:tblpPr w:tblpX=\"0\"/></w:tblPr>" + cell + "</w:tbl>"
        + "<w:tbl><w:tr><w:tc><w:p/><w:tbl>" + cell + "</w:tbl></w:tc></w:tr></w:tbl>"
        + "<w:p><w:r><w:drawing><w:txbxContent><w:tbl>" + cell
        + "</w:tbl></w:txbxContent></w:drawing></w:r></w:p>"
        + "</w:body></w:document>";

    var inventory = new TableParser().parseInventory(xml.getBytes(StandardCharsets.UTF_8), null, null);

    assertTrue(inventory.complete());
    assertEquals(List.of(TableModel.FlowPosition.INLINE_BODY, TableModel.FlowPosition.FLOATING,
        TableModel.FlowPosition.INLINE_BODY, TableModel.FlowPosition.UNKNOWN,
        TableModel.FlowPosition.UNKNOWN),
        inventory.tables().stream().map(TableModel::flowPosition).toList());
    assertEquals(List.of(List.of(0, 0), List.of(0, 1), List.of(0, 2),
        List.of(0, 2, 0, 0, 1), List.of(0, 3, 0, 0, 0, 0)), inventory.tables().stream()
            .map(table -> table.source().elementPath()).toList());
  }

  @Test
  void linksCaptionBeforeTableAndReadsThreeLineEvidence() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表1-1 测试数据</w:t></w:r></w:p><w:tbl><w:tblPr><w:tblBorders>"
        + "<w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tblBorders></w:tblPr>"
        + "<w:tr><w:tc><w:p/></w:tc></w:tr><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";
    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);
    assertEquals("表1-1 测试数据", table.captionText());
    assertTrue(table.captionBefore());
    assertFalse(table.layoutNeedsReview());
    assertTrue(table.topBorder() && table.middleBorder() && table.bottomBorder());
    assertFalse(table.verticalBorders());
    assertFalse(table.hasTableStyle());
  }

  @Test
  void readsRowsWrappedByCustomXmlBlock() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:customXml w:uri=\"urn:example\" w:element=\"rows\">"
        + "<w:tr><w:tc><w:p><w:r><w:t>表头</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>数据</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:customXml></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(2, table.rows());
    assertEquals(1, table.columns());
    assertEquals(java.util.List.of("表头"), table.headerTexts());
  }

  @Test
  void doesNotTreatDottedTopBorderAsTheRequiredSingleLine() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"dotted\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/>"
        + "</w:tblBorders></w:tblPr><w:tr><w:tc><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertFalse(table.topBorder());
  }

  @Test
  void acceptsRequiredSingleLineWithoutInventingAnUnspecifiedBorderWidth() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"8\" w:color=\"FF0000\" w:space=\"2\"/>"
        + "</w:tblBorders></w:tblPr><w:tr><w:tc><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.topBorder());
  }

  @Test
  void readsRightAlignedSharedUnitBetweenCaptionAndTable() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表1-1 测试数据</w:t></w:r></w:p>"
        + "<w:p><w:pPr><w:jc w:val=\"right\"/></w:pPr><w:r><w:t>单位：mm</w:t></w:r></w:p>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>长度</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("表1-1 测试数据", table.captionText());
    assertTrue(table.captionBefore());
    assertEquals("单位：mm", table.sharedUnitText());
    assertTrue(table.sharedUnitRightAligned());
  }

  @Test
  void resolvesRightAlignedSharedUnitThroughParagraphStyleInheritance() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表1-1 测试数据</w:t></w:r></w:p>"
        + "<w:p><w:pPr><w:pStyle w:val=\"UnitLine\"/></w:pPr>"
        + "<w:r><w:t>单位：mm</w:t></w:r></w:p>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>长度</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";
    String styles = "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
        + "<w:style w:type=\"paragraph\" w:styleId=\"RightBase\"><w:pPr><w:jc w:val=\"right\"/>"
        + "</w:pPr></w:style>"
        + "<w:style w:type=\"paragraph\" w:styleId=\"UnitLine\"><w:basedOn w:val=\"RightBase\"/>"
        + "</w:style></w:styles>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8),
        styles.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("单位：mm", table.sharedUnitText());
    assertTrue(table.sharedUnitRightAligned());
  }

  @Test
  void readsPlainUnitOnRightSideOfTableTopLine() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表1-2 测试数据</w:t></w:r></w:p>"
        + "<w:p><w:pPr><w:jc w:val=\"right\"/></w:pPr><w:r><w:t>mm</w:t></w:r></w:p>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>长度</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("mm", table.sharedUnitText());
    assertTrue(table.sharedUnitRightAligned());
  }

  @Test
  void recordsSharedUnitButDoesNotClaimItIsOnTheRightWithoutAlignmentEvidence() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表1-1 测试数据</w:t></w:r></w:p>"
        + "<w:p><w:pPr><w:jc w:val=\"left\"/></w:pPr><w:r><w:t>单位：mm</w:t></w:r></w:p>"
        + "<w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("单位：mm", table.sharedUnitText());
    assertFalse(table.sharedUnitRightAligned());
  }

  @Test
  void recognizesSharedUnitWrittenWithNonBreakingSpaces() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表1-1 数据</w:t></w:r></w:p>"
        + "<w:p><w:pPr><w:jc w:val=\"right\"/></w:pPr><w:r><w:t>单位\u00a0：\u00a0mm</w:t></w:r></w:p>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>长度</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("单位\u00a0：\u00a0mm", table.sharedUnitText());
    assertTrue(table.sharedUnitRightAligned());
  }

  @Test
  void preservesCaptionWhitespaceForExactRuleValidation() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t xml:space=\"preserve\"> 表3-1　测试数据 </w:t></w:r></w:p>"
        + "<w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(" 表3-1　测试数据 ", table.captionText());
  }

  @Test
  void recordsExplicitTableStyleForLayoutClassification() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblStyle w:val=\"TableGrid\"/></w:tblPr>"
        + "<w:tr><w:tc><w:p/></w:tc><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.hasTableStyle());
  }

  @Test
  void resolvesUnstyledTableWhenStylesPartHasNoDefaultTableStyle() {
    String document = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";
    String styles = "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
        + "<w:style w:type=\"table\" w:styleId=\"CustomTable\"><w:tblPr><w:tblBorders>"
        + "<w:top w:val=\"single\" w:sz=\"4\"/></w:tblBorders></w:tblPr></w:style></w:styles>";

    var table = new TableParser().parse(document.getBytes(StandardCharsets.UTF_8),
        styles.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.tableStyleBorderEvidenceResolved());
    assertFalse(table.hasTableStyle());
    assertFalse(table.topBorder());
  }

  @Test
  void resolvesInheritedWholeTableBordersFromTableStyles() {
    String document = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblStyle w:val=\"ThesisTable\"/></w:tblPr>"
        + "<w:tr><w:tc><w:p/></w:tc></w:tr><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";
    String styles = "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
        + "<w:style w:type=\"table\" w:styleId=\"BaseTable\"><w:tblPr><w:tblBorders>"
        + "<w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tblBorders></w:tblPr></w:style>"
        + "<w:style w:type=\"table\" w:styleId=\"ThesisTable\"><w:basedOn w:val=\"BaseTable\"/>"
        + "<w:tblStylePr w:type=\"wholeTable\"><w:tblPr><w:tblBorders>"
        + "<w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tblBorders></w:tblPr></w:tblStylePr></w:style></w:styles>";

    var table = new TableParser().parse(document.getBytes(StandardCharsets.UTF_8),
        styles.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.hasTableStyle());
    assertTrue(table.tableStyleBorderEvidenceResolved());
    assertTrue(table.topBorder() && table.middleBorder() && table.bottomBorder());
  }

  @Test
  void doesNotClaimUnsupportedConditionalTableBordersAreResolved() {
    String document = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblStyle w:val=\"ConditionalTable\"/></w:tblPr>"
        + "<w:tr><w:tc><w:p/></w:tc></w:tr><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";
    String styles = "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
        + "<w:style w:type=\"table\" w:styleId=\"ConditionalTable\"><w:tblStylePr w:type=\"firstRow\">"
        + "<w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr>"
        + "</w:tblStylePr></w:style></w:styles>";

    var table = new TableParser().parse(document.getBytes(StandardCharsets.UTF_8),
        styles.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.hasTableStyle());
    assertFalse(table.tableStyleBorderEvidenceResolved());
  }

  @Test
  void marksLegacyHorizontalMergeBorderEvidenceUnresolved() {
    String document = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:tcPr><w:hMerge w:val=\"restart\"/></w:tcPr><w:p/></w:tc>"
        + "<w:tc><w:tcPr><w:hMerge w:val=\"continue\"/></w:tcPr><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p/></w:tc><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(document.getBytes(StandardCharsets.UTF_8)).get(0);

    assertFalse(table.tableStyleBorderEvidenceResolved());
  }

  @Test
  void readsThreeLineEvidenceStoredOnCellsWhenTableBordersAreAbsent() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.topBorder() && table.middleBorder() && table.bottomBorder());
    assertFalse(table.verticalBorders());
  }

  @Test
  void doesNotTreatMisplacedCellBordersAsOuterTableEdges() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertFalse(table.topBorder());
    assertTrue(table.middleBorder());
    assertFalse(table.bottomBorder());
  }

  @Test
  void includesRowExceptionBordersWhenResolvingTableLines() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tblPrEx><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/>"
        + "<w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tblBorders></w:tblPrEx><w:tc><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tblPrEx><w:tblBorders><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tblBorders></w:tblPrEx>"
        + "<w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.topBorder());
    assertTrue(table.middleBorder());
    assertTrue(table.bottomBorder());
  }

  @Test
  void doesNotTreatBorderBelowLaterBodyRowAsHeaderSeparator() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.topBorder());
    assertFalse(table.middleBorder());
    assertTrue(table.bottomBorder());
  }

  @Test
  void doesNotTreatPartialCellEdgesAsFullWidthThreeLineTableBorders() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc><w:tc><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertFalse(table.topBorder());
    assertFalse(table.middleBorder());
    assertFalse(table.bottomBorder());
  }

  @Test
  void recognizesFullWidthBordersAcrossMergedHeaderCells() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblGrid><w:gridCol w:w=\"1200\"/><w:gridCol w:w=\"1200\"/></w:tblGrid>"
        + "<w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"2\"/><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.topBorder());
    assertTrue(table.middleBorder());
    assertTrue(table.bottomBorder());
  }

  @Test
  void recognizesThreeLinesWhenTrailingGridSlotsAreOmittedUntilLaterMergedRows() {
    String top = singleBorder("top");
    String bottom = singleBorder("bottom");
    String rows = borderRow(0, 1, borderCell(1, top + bottom) + borderCell(1, top + bottom))
        + borderRow(0, 1, borderCell(1, top) + borderCell(1, top))
        + borderRow(0, 1, borderCell(1, "") + borderCell(1, "")).repeat(3)
        + borderRow(0, 0, borderCell(1, "") + borderCell(2, ""))
        + borderRow(0, 0, borderCell(1, bottom) + borderCell(2, bottom));

    var table = parseBorderTable(3, rows);

    assertEquals(7, table.rows());
    assertTrue(table.xmlNumericValuesValid());
    assertAll(() -> assertTrue(table.topBorder()), () -> assertTrue(table.middleBorder()),
        () -> assertTrue(table.bottomBorder()));
  }

  @Test
  void recognizesBordersOnlyAcrossRealCellsBetweenLeadingAndTrailingOmittedSlots() {
    String borders = singleBorder("top") + singleBorder("bottom");
    String rows = borderRow(2, 1, borderCell(2, borders) + borderCell(1, borders)).repeat(2);

    var table = parseBorderTable(6, rows);

    assertAll(() -> assertTrue(table.topBorder()), () -> assertTrue(table.middleBorder()),
        () -> assertTrue(table.bottomBorder()));
  }

  @Test
  void doesNotRequireOuterRowsToCoverGridColumnsUsedOnlyByAnotherRow() {
    String borders = singleBorder("top") + singleBorder("bottom");
    String rows = borderRow(0, 0, borderCell(1, borders).repeat(2))
        + borderRow(0, 0, borderCell(1, "").repeat(4))
        + borderRow(0, 0, borderCell(1, singleBorder("bottom")).repeat(2));

    var table = parseBorderTable(4, rows);

    assertAll(() -> assertTrue(table.topBorder()), () -> assertTrue(table.middleBorder()),
        () -> assertTrue(table.bottomBorder()));
  }

  @Test
  void checksHeaderSeparatorOnlyWhereRealCellsOnBothRowsAreAdjacent() {
    String rows = borderRow(0, 1, borderCell(1, "") + borderCell(1, singleBorder("bottom")))
        + borderRow(1, 0, borderCell(1, "").repeat(2));

    var table = parseBorderTable(3, rows);

    assertTrue(table.middleBorder());
  }

  @Test
  void doesNotBorrowBordersFromDifferentColumnsAcrossOffsetRows() {
    String rows = borderRow(0, 1, borderCell(1, singleBorder("bottom")) + borderCell(1, ""))
        + borderRow(1, 0, borderCell(1, "") + borderCell(1, singleBorder("top")));

    var table = parseBorderTable(3, rows);

    assertFalse(table.middleBorder());
  }

  @Test
  void doesNotInventHeaderSeparatorWhenOffsetRowsHaveNoAdjacentCells() {
    String rows = borderRow(0, 1, borderCell(1, singleBorder("bottom")))
        + "<w:tr><w:trPr><w:gridBefore w:val=\"1\"/></w:trPr>"
        + "<w:tblPrEx><w:tblBorders>" + singleBorder("top") + "</w:tblBorders></w:tblPrEx>"
        + borderCell(1, "") + "</w:tr>";

    var table = parseBorderTable(2, rows);

    assertFalse(table.middleBorder());
  }

  @Test
  void doesNotTreatRowsWithoutRealCellsAsBorderEvidence() {
    String tableBorders = "<w:tblPr><w:tblBorders>" + singleBorder("top")
        + singleBorder("insideH") + singleBorder("bottom") + "</w:tblBorders></w:tblPr>";

    var table = parseBorderTable(2, tableBorders + "<w:tr/><w:tr/>");

    assertAll(() -> assertFalse(table.topBorder()), () -> assertFalse(table.middleBorder()),
        () -> assertFalse(table.bottomBorder()));
  }

  @Test
  void requiresBordersOnWrappedCellsEvenWithoutDeclaredGridColumns() {
    String borders = singleBorder("top") + singleBorder("bottom");
    String cells = borderCell(1, borders) + "<w:customXml>" + borderCell(1, "") + "</w:customXml>";

    var table = parseBorderTable(0, borderRow(0, 0, cells).repeat(2));

    assertAll(() -> assertFalse(table.topBorder()), () -> assertFalse(table.middleBorder()),
        () -> assertFalse(table.bottomBorder()));
  }

  @Test
  void combinesOnlyCorrespondingMergedCellEdgesWithoutOverridingExplicitNil() {
    String nilBottom = "<w:bottom w:val=\"nil\"/>";
    String nilTop = "<w:top w:val=\"nil\"/>";
    String upper = borderRow(1, 1, borderCell(2, singleBorder("bottom")) + borderCell(1, nilBottom));
    String lower = borderRow(1, 1, borderCell(1, nilTop).repeat(2) + borderCell(1, singleBorder("top")));
    String tableBorders = "<w:tblPr><w:tblBorders>" + singleBorder("insideH")
        + "</w:tblBorders></w:tblPr>";

    assertTrue(parseBorderTable(5, tableBorders + upper + lower).middleBorder());
    assertFalse(parseBorderTable(5, tableBorders + upper
        + lower.replace(singleBorder("top"), nilTop)).middleBorder());
  }

  @Test
  void requiresBordersOnExplicitEmptyCellsAlongsideOmittedSlots() {
    String borders = singleBorder("top") + singleBorder("bottom");
    String rows = borderRow(1, 1, borderCell(1, borders) + borderCell(1, "")).repeat(2);

    var table = parseBorderTable(4, rows);

    assertAll(() -> assertFalse(table.topBorder()), () -> assertFalse(table.middleBorder()),
        () -> assertFalse(table.bottomBorder()));
  }

  @Test
  void preservesExplicitNilOverridesOnMergedCellsBetweenOmittedSlots() {
    String rows = borderRow(1, 1,
        borderCell(2, "<w:top w:val=\"nil\"/><w:bottom w:val=\"nil\"/>")).repeat(2);
    String tableBorders = "<w:tblPr><w:tblBorders>" + singleBorder("top")
        + singleBorder("insideH") + singleBorder("bottom") + "</w:tblBorders></w:tblPr>";

    var table = parseBorderTable(4, tableBorders + rows);

    assertAll(() -> assertFalse(table.topBorder()), () -> assertFalse(table.middleBorder()),
        () -> assertFalse(table.bottomBorder()));
  }

  @Test
  void rejectsInvalidOccupancyNumbersEvenWhenAllRealCellsHaveBorders() {
    String borders = singleBorder("top") + singleBorder("bottom");
    String validRows = borderRow(1, 1, borderCell(2, borders)).repeat(2);
    for (String invalidRows : List.of(
        validRows.replace("gridBefore w:val=\"1\"", "gridBefore w:val=\"-1\""),
        validRows.replace("gridAfter w:val=\"1\"", "gridAfter w:val=\"2147483648\""),
        validRows.replace("gridSpan w:val=\"2\"", "gridSpan w:val=\"0\""))) {
      var table = parseBorderTable(4, invalidRows);

      assertFalse(table.xmlNumericValuesValid());
      assertAll(() -> assertFalse(table.topBorder()), () -> assertFalse(table.middleBorder()),
          () -> assertFalse(table.bottomBorder()));
    }
  }

  @Test
  void letsExplicitCellNilBordersOverrideTableBorders() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tblBorders></w:tblPr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"nil\"/><w:bottom w:val=\"nil\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"nil\"/><w:bottom w:val=\"nil\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertFalse(table.topBorder());
    assertFalse(table.middleBorder());
    assertFalse(table.bottomBorder());
  }

  @Test
  void letsExplicitCellBordersOverrideTableNilBorders() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"nil\"/><w:insideH w:val=\"nil\"/><w:bottom w:val=\"nil\"/></w:tblBorders></w:tblPr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tcBorders></w:tcPr><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.topBorder());
    assertTrue(table.middleBorder());
    assertTrue(table.bottomBorder());
  }

  @Test
  void doesNotUseNestedTableBordersForOuterTable() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p/><w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/></w:tblBorders></w:tblPr>"
        + "<w:tr><w:tc><w:p/></w:tc></w:tr><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var tables = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8));

    assertEquals(2, tables.size());
    assertFalse(tables.get(0).topBorder());
    assertTrue(tables.get(1).topBorder());
  }

  @Test
  void keepsCaptionWhenItAppearsAfterTableAndMarksOrder() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "<w:p><w:r><w:t>表1-2 表题在下方</w:t></w:r></w:p></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("表1-2 表题在下方", table.captionText());
    assertFalse(table.captionBefore());
  }

  @Test
  void assignsFollowingFloatingCaptionsOnceIncludingAContinuationWithOldComments() {
    String original = "<w:p><w:commentRangeStart w:id=\"2\"/><w:r><w:t>表3-</w:t></w:r>"
        + "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
        + "<w:r><w:instrText xml:space=\"preserve\"> SEQ 表3- \\* ARABIC </w:instrText></w:r>"
        + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>2</w:t></w:r>"
        + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>"
        + "<w:r><w:t xml:space=\"preserve\"> 家长问卷调查基本情况</w:t></w:r>"
        + "<w:commentRangeEnd w:id=\"2\"/><w:r><w:commentReference w:id=\"2\"/></w:r></w:p>";
    String continuation = "<w:p><w:r><w:t>续表</w:t></w:r>"
        + "<w:fldSimple w:instr=\" REF _Ref14049 \\h \\* MERGEFORMAT \">"
        + "<w:r><w:t>3-2</w:t></w:r></w:fldSimple></w:p>";
    var tables = parseCaptionBody(captionTable(true, "工人") + original
        + captionTable(true, "教师") + continuation);

    assertEquals(List.of("表3-2 家长问卷调查基本情况", "续表3-2"),
        tables.stream().map(TableModel::captionText).toList());
    assertFalse(tables.get(0).captionBefore());
    assertFalse(tables.get(1).captionBefore());
    assertEquals(List.of(0, 1), tables.get(0).captionSource().elementPath());
    assertEquals(List.of(0, 3), tables.get(1).captionSource().elementPath());
    assertEquals(2, tables.stream().map(TableModel::captionSource).distinct().count());
    assertEquals(List.of("变量", "类别"), tables.get(1).headerTexts());
    assertEquals(List.of(List.of("职业", "教师")), tables.get(1).dataRowTexts());
  }

  @Test
  void assignsAChainOfFollowingFloatingCaptionsBySourceRatherThanNumber() {
    var tables = parseCaptionBody(captionTable(true, "第一项")
        + captionParagraph("表3-1 第一张") + captionTable(true, "第二项")
        + captionParagraph("表3-2 第二张") + captionTable(true, "第三项")
        + captionParagraph("表3-3 第三张"));

    assertEquals(List.of("表3-1 第一张", "表3-2 第二张", "表3-3 第三张"),
        tables.stream().map(TableModel::captionText).toList());
    assertEquals(3, tables.stream().map(TableModel::captionSource).distinct().count());
    assertTrue(tables.stream().noneMatch(TableModel::captionBefore));
    assertTrue(tables.stream().noneMatch(TableModel::layoutNeedsReview));
  }

  @Test
  void preservesDistinctPrecedingCaptionsForInlineAndFloatingTables() {
    for (boolean floating : List.of(false, true)) {
      var tables = parseCaptionBody(captionParagraph("表3-1 第一张")
          + captionTable(floating, "第一项") + captionParagraph("表3-2 第二张")
          + captionTable(floating, "第二项"));

      assertEquals(List.of("表3-1 第一张", "表3-2 第二张"),
          tables.stream().map(TableModel::captionText).toList());
      assertTrue(tables.stream().allMatch(TableModel::captionBefore));
      assertEquals(2, tables.stream().map(TableModel::captionSource).distinct().count());
      assertTrue(tables.stream().noneMatch(TableModel::layoutNeedsReview));
    }
  }

  @Test
  void doesNotCollapseIndependentCaptionsWithTheSameNumber() {
    var tables = parseCaptionBody(captionTable(true, "第一项")
        + captionParagraph("表3-1 第一张") + captionTable(true, "第二项")
        + captionParagraph("表3-1 真正重复编号的第二张"));

    assertEquals(List.of("表3-1 第一张", "表3-1 真正重复编号的第二张"),
        tables.stream().map(TableModel::captionText).toList());
    assertNotEquals(tables.get(0).captionSource(), tables.get(1).captionSource());
    assertTrue(tables.stream().noneMatch(TableModel::layoutNeedsReview));
  }

  @Test
  void doesNotLendOneSharedCaptionToTwoFloatingTables() {
    var tables = parseCaptionBody(captionTable(true, "第一项")
        + captionParagraph("表3-1 归属不能确定") + captionTable(true, "第二项"));

    assertTrue(tables.stream().allMatch(TableModel::layoutNeedsReview));
    assertTrue(tables.stream().allMatch(table -> table.captionSource() == null));
    assertTrue(tables.stream().allMatch(table -> table.captionText() == null));
  }

  @Test
  void doesNotChooseBetweenTwoDifferentCaptionsAroundOneFloatingTable() {
    var table = parseCaptionBody(captionParagraph("表3-1 前面的表题")
        + captionTable(true, "数据") + captionParagraph("表3-2 后面的表题")).getFirst();

    assertTrue(table.layoutNeedsReview());
    assertNull(table.captionText());
    assertNull(table.captionSource());
  }

  @Test
  void keepsAnInTableCaptionInsteadOfBorrowingTheFollowingTablesCaption() {
    String inTable = "<w:tbl><w:tblGrid><w:gridCol w:w=\"1200\"/>"
        + "<w:gridCol w:w=\"1200\"/></w:tblGrid><w:tr><w:tc>"
        + "<w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr>"
        + captionParagraph("表3-1 表内题名") + "</w:tc></w:tr>"
        + "<w:tr>" + xmlCell("变量") + xmlCell("类别") + "</w:tr>"
        + "<w:tr>" + xmlCell("职业") + xmlCell("工人") + "</w:tr></w:tbl>";
    var tables = parseCaptionBody(inTable + captionParagraph("表3-2 独立第二张")
        + captionTable(false, "教师"));

    assertEquals(List.of("表3-1 表内题名", "表3-2 独立第二张"),
        tables.stream().map(TableModel::captionText).toList());
    assertTrue(tables.stream().allMatch(TableModel::captionBefore));
    assertEquals(List.of("变量", "类别"), tables.getFirst().headerTexts());
  }

  @Test
  void provenFloatingDataTailReleasesTheNextIndependentTablesCaption() {
    var tables = parseCaptionBody(captionParagraph("表3-1 第一张")
        + floatingCaptionFragment(1797, false) + floatingCaptionFragment(1797, true)
        + captionParagraph("表3-2 独立第二张") + captionTable(false, "教师"));

    assertEquals("表3-1 第一张", tables.get(0).captionText());
    assertNotNull(tables.get(1).fragmentEvidence());
    assertEquals(tables.get(0).source(), tables.get(1).fragmentEvidence().originalSource());
    assertNull(tables.get(1).captionText());
    assertFalse(tables.get(1).layoutNeedsReview());
    assertEquals("表3-2 独立第二张", tables.get(2).captionText());
    assertTrue(tables.get(2).captionBefore());
    assertFalse(tables.get(2).layoutNeedsReview());
  }

  @Test
  void unprovenFloatingDataTailCannotReleaseASharedCaption() {
    var tables = parseCaptionBody(captionParagraph("表3-1 第一张")
        + floatingCaptionFragment(1797, false) + floatingCaptionFragment(1798, true)
        + captionParagraph("表3-2 归属不能确定") + captionTable(false, "教师"));

    assertNull(tables.get(1).fragmentEvidence());
    assertTrue(tables.get(1).layoutNeedsReview());
    assertTrue(tables.get(2).layoutNeedsReview());
    assertNull(tables.get(1).captionText());
    assertNull(tables.get(2).captionText());
  }

  @Test
  void captionMatchingDoesNotCrossSubstantiveOrUnknownXmlBarriers() {
    for (String barrier : List.of(captionParagraph("中间正文"),
        "<w:p><w:r><w:drawing/></w:r></w:p>",
        "<w:p><w:r><w:pict/></w:r></w:p>",
        "<w:p><w:pPr><w:sectPr/></w:pPr></w:p>",
        "<w:sdt><w:sdtContent><w:p/></w:sdtContent></w:sdt>",
        "<other:unknown xmlns:other=\"urn:unknown\"/>")) {
      var before = parseCaptionBody(captionParagraph("表3-1 隔开的表题")
          + barrier + captionTable(false, "工人")).getFirst();
      var after = parseCaptionBody(captionTable(false, "工人")
          + barrier + captionParagraph("表3-1 隔开的表题")).getFirst();

      assertNull(before.captionText(), barrier);
      assertNull(after.captionText(), barrier);
    }
  }

  @Test
  void sharedUnitParagraphDoesNotHideAnObjectOrSectionBetweenCaptionAndTable() {
    for (String barrier : List.of("<w:r><w:drawing/></w:r>",
        "<w:r><w:pict/></w:r>", "<w:pPr><w:sectPr/></w:pPr>")) {
      var table = parseCaptionBody(captionParagraph("表3-1 隔开的表题")
          + "<w:p>" + barrier + "<w:r><w:t>单位：cm</w:t></w:r></w:p>"
          + captionTable(false, "工人")).getFirst();

      assertNull(table.captionText(), barrier);
    }
    var ordinaryUnit = parseCaptionBody(captionParagraph("表3-1 普通共享单位")
        + captionParagraph("单位：cm") + captionTable(false, "工人")).getFirst();
    assertEquals("表3-1 普通共享单位", ordinaryUnit.captionText());
    assertTrue(ordinaryUnit.captionBefore());
  }

  private static List<TableModel> parseCaptionBody(String body) {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
        + "<w:body>" + body + "</w:body></w:document>";
    return new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8));
  }

  private static String captionParagraph(String caption) {
    return "<w:p><w:r><w:t>" + caption + "</w:t></w:r></w:p>";
  }

  private static String captionTable(boolean floating, String category) {
    return "<w:tbl>" + (floating ? "<w:tblPr><w:tblpPr w:horzAnchor=\"page\""
        + " w:vertAnchor=\"text\" w:tblpX=\"1797\" w:tblpY=\"513\"/></w:tblPr>" : "")
        + "<w:tblGrid><w:gridCol w:w=\"1200\"/><w:gridCol w:w=\"1200\"/></w:tblGrid>"
        + "<w:tr>" + xmlCell("变量") + xmlCell("类别") + "</w:tr>"
        + "<w:tr>" + xmlCell("职业") + xmlCell(category) + "</w:tr></w:tbl>";
  }

  private static String floatingCaptionFragment(int x, boolean tail) {
    String border = "<w:top w:val=\"single\"/><w:bottom w:val=\"single\"/>";
    String header = "<w:tr><w:tc><w:tcPr><w:tcBorders>" + border
        + "</w:tcBorders></w:tcPr>" + captionParagraph("变量") + "</w:tc>"
        + "<w:tc><w:tcPr><w:tcBorders>" + border
        + "</w:tcBorders></w:tcPr>" + captionParagraph("类别") + "</w:tc></w:tr>";
    String data = "<w:tr>" + xmlCell("职业") + xmlCell("工人") + "</w:tr>";
    return "<w:tbl><w:tblPr><w:tblpPr w:horzAnchor=\"page\" w:vertAnchor=\"text\""
        + " w:tblpX=\"" + x + "\" w:tblpY=\"513\"/>"
        + "<w:tblW w:w=\"2400\" w:type=\"dxa\"/></w:tblPr>"
        + "<w:tblGrid><w:gridCol w:w=\"1200\"/><w:gridCol w:w=\"1200\"/></w:tblGrid>"
        + (tail ? data : header + data) + "</w:tbl>";
  }

  @Test
  void recognizesContinuationCaptionBeforeTable() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>续表4-7</w:t></w:r></w:p><w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("续表4-7", table.captionText());
    assertTrue(table.captionBefore());
  }

  @Test
  void recognizesAppendixTableCaption() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表B2 接口定义</w:t></w:r></w:p><w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("表B2 接口定义", table.captionText());
  }

  @Test
  void recognizesCaptionAcrossWordBookmarkMarkers() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:p><w:r><w:t>表4-1 设备属性</w:t></w:r></w:p><w:bookmarkEnd w:id=\"2\"/>"
        + "<w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("表4-1 设备属性", table.captionText());
    assertTrue(table.captionBefore());
  }

  @Test
  void doesNotAttachContinuationCaptionToFragmentBeforeCaption() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>video_url</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "<w:p><w:r><w:t>续表4-3</w:t></w:r></w:p>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>字段名</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var tables = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8));

    assertNull(tables.get(0).captionText());
    assertEquals("续表4-3", tables.get(1).captionText());
    assertTrue(tables.get(1).captionBefore());
  }

  @Test
  void readsCaptionInsideMergedFirstRowAndActualRepeatedHeader() {
    List<String> expected = List.of("因素名称", "年级", "N", "平均值", "标准差", "F", "P");
    for (boolean headerMarker : List.of(true, false)) {
      var tables = new TableParser().parse(
          inTableCaptionFixture(headerMarker, "P").getBytes(StandardCharsets.UTF_8));

      assertEquals(2, tables.size());
      assertEquals("表3-4 不同年级专业认同感差异分析", tables.get(0).captionText());
      assertNotNull(tables.get(0).captionSource());
      assertTrue(tables.get(0).captionBefore());
      assertEquals(expected, tables.get(0).headerTexts());
      assertEquals("续表3-4", tables.get(1).captionText());
      assertEquals(expected, tables.get(1).headerTexts());
    }
  }

  @Test
  void readsInTableCaptionWhenHeaderAlsoContainsMergedCells() {
    String grid = "<w:tblGrid>" + "<w:gridCol w:w=\"1200\"/>".repeat(7) + "</w:tblGrid>";
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl>" + grid
        + "<w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"7\"/></w:tcPr>"
        + "<w:p><w:r><w:t>表3-7 合并列表头统计</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr>"
        + "<w:p><w:r><w:t>分类</w:t></w:r></w:p></w:tc>"
        + xmlCell("年级") + xmlCell("N") + xmlCell("平均值")
        + xmlCell("F") + xmlCell("P") + "</w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("表3-7 合并列表头统计", table.captionText());
    assertEquals(List.of("分类", "年级", "N", "平均值", "F", "P"), table.headerTexts());
  }

  @Test
  void preservesActualDifferenceInRepeatedHeaderAfterSkippingCaptionRow() {
    var tables = new TableParser().parse(
        inTableCaptionFixture(false, "显著性").getBytes(StandardCharsets.UTF_8));

    assertEquals(List.of("因素名称", "年级", "N", "平均值", "标准差", "F", "P"),
        tables.get(0).headerTexts());
    assertEquals(List.of("因素名称", "年级", "N", "平均值", "标准差", "F", "显著性"),
        tables.get(1).headerTexts());
  }

  @Test
  void comparesRealContinuationHeadersThroughParserAndRuleEngine() {
    for (boolean headerMarker : List.of(true, false)) {
      assertEquals(List.of(), continuationHeaderIssues(inTableCaptionFixture(headerMarker, "P")));
      assertEquals(List.of("TABLE_CONTINUATION_HEADER_MISMATCH"),
          continuationHeaderIssues(inTableCaptionFixture(headerMarker, "显著性")));
    }
  }

  private static List<String> continuationHeaderIssues(String xml) {
    var tables = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8));
    var document = new ParsedDocument("source", List.of(), List.of(), List.of(),
        tables, List.of(), List.of(), List.of());
    return new RuleEngine().check(document, RuleSet.schoolV1()).stream()
        .filter(result -> "TAB-08".equals(result.ruleId()))
        .map(result -> result.reasonCode())
        .toList();
  }

  private static String inTableCaptionFixture(boolean headerMarker, String continuationLastHeading) {
    String grid = "<w:tblGrid>" + "<w:gridCol w:w=\"1200\"/>".repeat(7) + "</w:tblGrid>";
    String captionRow = "<w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"7\"/></w:tcPr>"
        + "<w:p><w:r><w:t>表3-4 不同年级专业认同感差异分析</w:t></w:r></w:p></w:tc></w:tr>";
    return "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl>" + grid + captionRow + headerRow(headerMarker, "P")
        + "<w:tr>" + xmlCell("专业认知") + "</w:tr></w:tbl>"
        + "<w:p><w:r><w:t>续表3-4</w:t></w:r></w:p>"
        + "<w:tbl>" + grid + headerRow(headerMarker, continuationLastHeading)
        + "<w:tr>" + xmlCell("专业适切") + "</w:tr></w:tbl></w:body></w:document>";
  }

  private static String headerRow(boolean headerMarker, String lastHeading) {
    StringBuilder row = new StringBuilder("<w:tr>");
    if (headerMarker) row.append("<w:trPr><w:tblHeader/></w:trPr>");
    for (String heading : List.of("因素名称", "年级", "N", "平均值", "标准差", "F", lastHeading))
      row.append(xmlCell(heading));
    return row.append("</w:tr>").toString();
  }

  private static String xmlCell(String text) {
    return "<w:tc><w:p><w:r><w:t>" + text + "</w:t></w:r></w:p></w:tc>";
  }

  @Test
  void rejectsOutOfRangeAndInvalidTableGeometryIntegersInsteadOfNormalizingThem() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblGrid><w:gridCol w:w=\"2147483648\"/></w:tblGrid>"
        + "<w:tr><w:trPr><w:gridBefore w:val=\"2147483648\"/><w:gridAfter w:val=\"-1\"/>"
        + "<w:trHeight w:val=\"2147483648\"/></w:trPr>"
        + "<w:tc><w:tcPr><w:gridSpan w:val=\"0\"/></w:tcPr><w:p/></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertFalse(table.xmlNumericValuesValid());
    assertTrue(table.columnWidthsTwips().isEmpty());
    assertTrue(table.rowHeightsTwips().isEmpty());
  }

  @Test
  void rejectsOutOfRangeBorderSpacingWithoutIntegerOverflow() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:space=\"4294967296\"/>"
        + "</w:tblBorders></w:tblPr><w:tr><w:tc><w:p/></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertFalse(table.topBorder());
  }

  @Test
  void parsesStrictOoXmlWordprocessingNamespace() {
    String xml = "<w:document xmlns:w=\"http://purl.oclc.org/ooxml/wordprocessingml/main\"><w:body>"
        + "<w:p><w:r><w:t>Table 5-3 Strict</w:t></w:r></w:p><w:tbl><w:tblPr><w:tblBorders>"
        + "<w:top w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/>"
        + "</w:tblBorders></w:tblPr><w:tr><w:tc><w:p/></w:tc></w:tr><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.topBorder() && table.middleBorder() && table.bottomBorder());
    assertNull(table.captionText());
  }

  @Test
  void readsCellStructureHeaderAndTableNote() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblGrid><w:gridCol w:w=\"1200\"/><w:gridCol w:w=\"2400\"/></w:tblGrid>"
        + "<w:tr><w:trPr><w:trHeight w:val=\"360\"/></w:trPr><w:tc><w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr><w:p><w:r><w:t>数量（个）</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl><w:p><w:r><w:t>注：数据来源于实验记录。</w:t></w:r></w:p></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertTrue(table.mergedCells());
    assertEquals(java.util.List.of(1200, 2400), table.columnWidthsTwips());
    assertEquals(java.util.List.of(360), table.rowHeightsTwips());
    assertEquals(java.util.List.of("数量（个）"), table.headerTexts());
    assertEquals("注：数据来源于实验记录。", table.noteText());
    assertFalse(table.repeatedPlaceholderText());
  }

  @Test
  void recordsOnlyRowsMarkedForRepeatInWordXml() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:trPr><w:tblHeader/></w:trPr><w:tc><w:p><w:r><w:t>列名</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:trPr><w:tblHeader w:val=\"0\"/></w:trPr><w:tc><w:p><w:r><w:t>数据行</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>未设置标记</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(List.of(0), table.repeatingHeaderRowIndexes());
  }

  @Test
  void skipsTestCaseDescriptionRowWhenSelectingHeader() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"4\"/></w:tcPr><w:p><w:r><w:t>测试用例编号：TC-01；模块名称：用户登录</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>编号</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>测试步骤</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>预期结果</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>实际结果</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>输入账号</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>登录成功</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>通过</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(List.of("编号", "测试步骤", "预期结果", "实际结果"), table.headerTexts());
    assertEquals(List.of(List.of("1", "输入账号", "登录成功", "通过")), table.dataRowTexts());
  }

  @Test
  void skipsPartiallySplitTestCaseDescriptionRowWhenSelectingHeader() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>娴嬭瘯鐢ㄤ緥缂栧彿锛歍C-02</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>妯″潡鍚嶇О锛氭敞鍐岃〃</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>缂栧彿</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>娴嬭瘯姝ラ</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>缁撴灉</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(List.of("缂栧彿", "娴嬭瘯姝ラ", "缁撴灉"), table.headerTexts());
  }

  @Test
  void skipsFullWidthDescriptionCellsWhenEachCellHasALabel() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>测试用例编号：TC-03</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>模块名称：用户注册</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>步骤</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>结果</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>输入验证码</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>注册成功</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        + "</w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(List.of("步骤", "结果"), table.headerTexts());
    assertEquals(List.of(List.of("输入验证码", "注册成功")), table.dataRowTexts());
  }

  @Test
  void locatesThreeLineMiddleBorderBelowHeaderAfterDescriptionRow() {
    String border = "<w:top w:val=\"single\" w:sz=\"4\"/><w:bottom w:val=\"single\" w:sz=\"4\"/>";
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblGrid><w:gridCol w:w=\"1000\"/><w:gridCol w:w=\"1000\"/></w:tblGrid>"
        + "<w:tblPr><w:tblBorders>" + border + "</w:tblBorders></w:tblPr>"
        + "<w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr>"
        + "<w:p><w:r><w:t>测试用例编号：TC-01</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\"/>"
        + "</w:tcBorders></w:tcPr><w:p><w:r><w:t>项目</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:tcPr><w:tcBorders><w:bottom w:val=\"single\" w:sz=\"4\"/>"
        + "</w:tcBorders></w:tcPr><w:p><w:r><w:t>结果</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>登录</w:t></w:r></w:p></w:tc>"
        + "<w:tc><w:p><w:r><w:t>通过</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(List.of("项目", "结果"), table.headerTexts());
    assertTrue(table.topBorder());
    assertTrue(table.middleBorder());
    assertTrue(table.bottomBorder());
  }

  @Test
  void keepsFirstRowAsHeaderForOrdinaryParameterTable() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>温度（℃）</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>时间（s）</w:t></w:r></w:p></w:tc></w:tr>"
        + "<w:tr><w:tc><w:p><w:r><w:t>25</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>10</w:t></w:r></w:p></w:tc></w:tr>"
        + "</w:tbl></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals(List.of("温度（℃）", "时间（s）"), table.headerTexts());
    assertEquals(List.of(List.of("25", "10")), table.dataRowTexts());
  }

  @Test
  void recognizesTableNoteAfterWordBookmarkMarker() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl><w:bookmarkEnd w:id=\"4\"/>"
        + "<w:p><w:r><w:t>注：单位为毫米。</w:t></w:r></w:p></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("注：单位为毫米。", table.noteText());
  }

  @Test
  void recognizesNumberedTableNote() {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tr><w:tc><w:p/></w:tc></w:tr></w:tbl>"
        + "<w:p><w:r><w:t>注1：单位为毫米。</w:t></w:r></w:p></w:body></w:document>";

    var table = new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);

    assertEquals("注1：单位为毫米。", table.noteText());
  }

  private static TableModel parseBorderTable(int columns, String rows) {
    String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
        + "<w:tbl><w:tblGrid>" + "<w:gridCol w:w=\"1000\"/>".repeat(columns) + "</w:tblGrid>"
        + rows + "</w:tbl></w:body></w:document>";
    return new TableParser().parse(xml.getBytes(StandardCharsets.UTF_8)).get(0);
  }

  private static String borderRow(int before, int after, String cells) {
    return "<w:tr><w:trPr><w:gridBefore w:val=\"" + before + "\"/><w:gridAfter w:val=\""
        + after + "\"/></w:trPr>" + cells + "</w:tr>";
  }

  private static String borderCell(int span, String borders) {
    return "<w:tc><w:tcPr><w:gridSpan w:val=\"" + span + "\"/><w:tcBorders>" + borders
        + "</w:tcBorders></w:tcPr><w:p/></w:tc>";
  }

  private static String singleBorder(String side) {
    return "<w:" + side + " w:val=\"single\" w:sz=\"4\" w:color=\"auto\" w:space=\"0\"/>";
  }
}
