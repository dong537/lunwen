package cn.luwneshacha.thesis.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.luwneshacha.thesis.document.ParagraphModel;
import cn.luwneshacha.thesis.document.ReferenceEntryModel;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class ReferenceTypeRulesTest {
  @ParameterizedTest
  @MethodSource("completeReferences")
  void acceptsTheFieldsRequiredByEachExplicitDocumentType(String text) {
    var references = parse(text);

    assertEquals(1, references.size());
    assertFalse(references.getFirst().needsReview(), references.toString());
    assertTrue(fieldFindings(references).isEmpty(), fieldFindings(references).toString());
  }

  private static Stream<String> completeReferences() {
    return Stream.of(
        "[1] 刘国钧，陈绍业，王凤翥.图书馆目录［M］.北京：高等教育出版社，1957：15-18.",
        "[1] 张磊.基于Internet的远程控制计算机网络实验系统[D].大连：大连海事大学，2012：113.",
        "[1] 作者.论文集[C].上海：出版社，2024：1-5.",
        "[1] 作者.报告[R].北京：研究院，2024：7-9+12.",
        "[1] 陈东晓.浅议建构主义对东亚安全前景的再认识[J].国际观察.2000，(4):12-13.",
        "[1] 作者.文章[J].期刊名，2024，10(2)：15-18+20.",
        "[1] 作者.文章［Ｊ］.期刊名，2024，(2)：15-18.",
        "[1] 谢希德.创造学习的思路[N].人民日报，2012-12-25(10).",
        "[1] 谢希德.创造学习的思路[Ｎ].人民日报，2012-12-25(10).",
        "[1] 作者.闰年新闻[N].报纸名，2024-02-29（08）.",
        "[1] 作者.新闻[N].报纸名，2024-02-29(02).https://example.edu/2025-01-01(99)",
        "[1] 张美金.基于ASP技术的远程教育系统体系结构的研究[EB/OL].[2003-05-01].http://example.edu/index.htm .",
        "[1] 作者.网络专著[M/OL].[2024-02-29].https://example.edu/book.",
        "[1] 作者.网络论文集[C/OL].[2024-02-29].https://example.edu/proceedings.",
        "[1] 作者.网络学位论文[D/OL].[2024-02-29].https://example.edu/thesis.",
        "[1] 作者.网络报告[R/OL].[2024-02-29].https://example.edu/report.",
        "[1] 作者.网络首发[J/OL].期刊名，2024：1-10.[2024-02-29].https://example.edu/article.");
  }

  @ParameterizedTest
  @ValueSource(strings = {"M", "C", "D", "R"})
  void printedPublicationTypesReportMissingPlaceAndPagesInOneFinding(String category) {
    var references = parse("[1] 作者.题名[" + category + "].出版机构，2024.");

    var findings = fieldFindings(references);
    assertEquals(1, findings.size(), findings.toString());
    assertTrue(findings.getFirst().actual().contains("出版地"), findings.toString());
    assertTrue(findings.getFirst().actual().contains("页码"), findings.toString());
    assertEquals(references.getFirst().source(), findings.getFirst().source());
  }

  @ParameterizedTest
  @MethodSource("missingFields")
  void reportsTheActualFieldRequiredByTheDocumentType(String text, String missing, String present) {
    var findings = fieldFindings(parse(text));

    assertEquals(1, findings.size(), findings.toString());
    assertTrue(findings.getFirst().actual().contains(missing), findings.toString());
    if (present != null) {
      String issues = findings.getFirst().actual().substring(findings.getFirst().actual().lastIndexOf("；缺少"));
      assertFalse(issues.contains(present), findings.toString());
    }
  }

  private static Stream<Arguments> missingFields() {
    return Stream.of(
        Arguments.of("[1] .题名[M].北京：出版社，2024：1-2.", "作者", "题名"),
        Arguments.of("[1] 作者.[M].北京：出版社，2024：1-2.", "题名", "作者"),
        Arguments.of("[1] 作者.题名[D].北京：，2024：1-2.", "出版者", null),
        Arguments.of("[1] 作者.题名[C].北京：出版社：1-2.", "出版年份", null),
        Arguments.of("[1] 作者.题名[J].2024，(2)：1-2.", "刊名", null),
        Arguments.of("[1] 作者.题名[N].2024-02-29(02).", "报纸名", null),
        Arguments.of("[1] 作者.题名[EB/OL].https://example.edu/resource.", "访问日期", null),
        Arguments.of("[1] 作者.题名[M/OL].[2024-02-29].", "网络地址", null));
  }

  @ParameterizedTest
  @MethodSource("incompleteNewspapers")
  void newspaperNeedsItsOwnCompletePublicationDateAndEdition(String details,
      String missing, String notMissing) {
    var findings = fieldFindings(parse("[1] 作者.新闻[N].报纸名，" + details));

    assertEquals(1, findings.size(), findings.toString());
    assertTrue(findings.getFirst().actual().contains(missing), findings.toString());
    if (notMissing != null)
      assertFalse(findings.getFirst().actual().substring(findings.getFirst().actual().lastIndexOf("；缺少"))
          .contains(notMissing), findings.toString());
  }

  private static Stream<Arguments> incompleteNewspapers() {
    return Stream.of(
        Arguments.of("2024：10.", "出版日期", null),
        Arguments.of("2024(10).", "出版日期", null),
        Arguments.of("2024-02-29：10.", "版次", "出版日期"),
        Arguments.of("2024-02-29.", "版次", "出版日期"),
        Arguments.of("2024-02-29(0).", "有效版次", "出版日期"),
        Arguments.of("2024：10.[2024-02-29].https://example.edu/news", "出版日期", null),
        Arguments.of("2024：10.[2024－02－29].", "出版日期", null),
        Arguments.of("2024：10.https://example.edu/2024-02-29(08)", "出版日期", null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"2023-02-29", "2024-02-30", "2024-13-01", "2024-00-01", "2024-04-31"})
  void newspaperRejectsImpossibleCalendarDatesWithoutCallingTheEditionMissing(String date) {
    var findings = fieldFindings(parse("[1] 作者.新闻[N].报纸名，" + date + "(08)."));

    assertEquals(1, findings.size(), findings.toString());
    String missing = findings.getFirst().actual().substring(findings.getFirst().actual().lastIndexOf("；缺少"));
    assertTrue(missing.contains("有效出版日期"), findings.toString());
    assertTrue(missing.contains(date), findings.toString());
    assertFalse(missing.contains("版次"), findings.toString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"EB/OL", "M/OL", "J/OL", "D/OL", "R/OL"})
  void onlineTypesRejectImpossibleAccessDatesWithSpecificFeedback(String category) {
    String publication = category.equals("J/OL") ? "期刊名，2024：1-10." : "";
    var findings = fieldFindings(parse("[1] 作者.网络资料[" + category + "]." + publication
        + "[2023-02-29].https://example.edu/resource"));

    assertEquals(1, findings.size(), findings.toString());
    assertTrue(findings.getFirst().actual().contains("有效访问日期"), findings.toString());
    assertTrue(findings.getFirst().actual().contains("2023-02-29"), findings.toString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"M/OL", "C/OL", "D/OL", "R/OL", "EB/OL"})
  void onlineResourcesDoNotInheritPaperPlaceYearAndPageRequirements(String category) {
    var findings = fieldFindings(parse("[1] 作者.资源[" + category
        + "].[2024-02-29].https://example.edu/resource"));

    assertTrue(findings.isEmpty(), findings.toString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"J", "Ｊ"})
  void existingJournalIssueIsNotReportedMissingWhenOnlyPagesAreMissing(String category) {
    var findings = fieldFindings(parse("[1] 作者.文章[" + category + "].期刊名，2024，(2)."));

    assertEquals(1, findings.size(), findings.toString());
    String missing = findings.getFirst().actual().substring(findings.getFirst().actual().lastIndexOf("；缺少"));
    assertTrue(missing.contains("页码"), findings.toString());
    assertFalse(missing.contains("期号"), findings.toString());
  }

  @ParameterizedTest
  @MethodSource("markersInsideTitles")
  void titleMarkersCannotSupplyMissingPublicationFields(String text, String missing) {
    var references = parse(text);

    assertEquals(1, references.size());
    assertFalse(references.getFirst().needsReview());
    var findings = fieldFindings(references);
    assertEquals(1, findings.size(), findings.toString());
    String issues = findings.getFirst().actual().substring(findings.getFirst().actual().lastIndexOf("；缺少"));
    assertTrue(issues.contains(missing), findings.toString());
  }

  private static Stream<Arguments> markersInsideTitles() {
    return Stream.of(
        Arguments.of("[1] 作者.[N]2024-02-29(08)新闻[N].报纸名，2024：10.", "出版日期"),
        Arguments.of("[1] 作者.[J]2024，(2)：1-2题名[J].期刊名，2024：1-2.", "期号"));
  }

  @ParameterizedTest
  @MethodSource("fieldsInsideIdentifiers")
  void identifiersCannotSupplyMissingAccessDatesOrPages(String text, String missing) {
    var findings = fieldFindings(parse(text));

    assertEquals(1, findings.size(), findings.toString());
    String issues = findings.getFirst().actual().substring(findings.getFirst().actual().lastIndexOf("；缺少"));
    assertTrue(issues.contains(missing), findings.toString());
  }

  private static Stream<Arguments> fieldsInsideIdentifiers() {
    return Stream.of(
        Arguments.of("[1] Author.Resource[EB/OL].https://example.edu/item?date=[2024-02-29]", "访问日期"),
        Arguments.of("[1] Author.Article[J].Journal,2024,10(2). DOI:10.1234/abc.", "页码"),
        Arguments.of("[1] Author.News[N].Newspaper,2024:10. DOI:10.1234/2024-02-29(08).", "出版日期"));
  }

  private static List<ReferenceEntryModel> parse(String text) {
    return cn.luwneshacha.thesis.document.ReferenceTestSupport.parse(List.of(paragraph("参考文献", 0), paragraph(text, 1)));
  }

  private static List<CheckResult> fieldFindings(List<ReferenceEntryModel> references) {
    return cn.luwneshacha.thesis.document.ReferenceTestSupport.checkEntries(references).stream()
        .filter(result -> result.reasonCode().equals("REFERENCE_FIELDS_MISSING")).toList();
  }

  private static ParagraphModel paragraph(String text, int index) {
    var source = new SourceAddress("word/document.xml", List.of(0, index), 0, text.length());
    return new ParagraphModel(List.of(new RunModel(text, null, null, null, 24, false, source)),
        null, null, null, null, null, source, null);
  }
}
