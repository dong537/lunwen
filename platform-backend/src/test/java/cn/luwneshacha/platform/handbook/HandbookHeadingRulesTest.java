package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookInspectorTest.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandbookHeadingRulesTest {
  @TempDir Path directory;

  @Test void missingNumericHeadingSeparatorUsesThesisCommentWithoutBodyConflict() throws Exception {
    Path file=documentWithTaskParagraphs(p("1.1国内研究现状"));
    String location=line(file,"1.1国内研究现状").location();

    List<HandbookResult.Issue> findings=new HandbookInspector().inspect(file).materials().getFirst().issues()
        .stream().filter(issue->issue.location().equals(location)).toList();

    assertTrue(findings.stream().anyMatch(issue->issue.ruleCode().startsWith("HB-TASK-FORMAT-HEADING-FAIL-")
        && issue.message().contains("编号和标题直接连在一起，需要留 1 格。请在编号后输入 1 个普通空格，再写标题。")),findings.toString());
    assertFalse(findings.stream().anyMatch(issue->issue.ruleName().contains("正文段落格式")),findings.toString());
  }

  @Test void numberedSectionLabelWithInlineContentIsStillCheckedAsAHeading() throws Exception {
    String title=formattedHeading("3.1预期结果：系统应实现稳定运行",20,null,null,460,"exact","宋体","Calibri");
    String proposal=proposal("测试系统").replace(p("三、预期结果")+p("实现系统"),title);
    Path file=writeDocument(task("测试系统"),proposal,defaultStyles(),null);
    String location=line(file,"3.1预期结果：系统应实现稳定运行").location();

    List<HandbookResult.Issue> findings=new HandbookInspector().inspect(file).materials().get(1).issues()
        .stream().filter(issue->issue.location().equals(location)).toList();

    assertTrue(findings.stream().anyMatch(issue->issue.ruleCode().equals(
        "HB-PROP-FORMAT-HEADING-FAIL-0001-HEAD-02-SPACING") && issue.message().contains("编号后输入 1 个普通空格")),
        findings.toString());
    assertTrue(findings.stream().anyMatch(issue->issue.ruleCode().equals(
        "HB-PROP-FORMAT-HEADING-FAIL-0001-HEADING-FONT") && issue.message().contains("中文改为黑体")),
        findings.toString());
    assertTrue(findings.stream().anyMatch(issue->issue.ruleCode().equals(
        "HB-PROP-FORMAT-HEADING-FAIL-0001-HEADING-LINE") && issue.message().contains("1.5 倍")),
        findings.toString());
    assertFalse(findings.stream().anyMatch(issue->issue.ruleCode().startsWith("HB-PROP-FORMAT-FAIL-")),
        "同一标题应使用论文标题规则，不能再按正文字体或行距重复判定："+findings);
  }

  @Test void chapterNumberInternalAsciiSpaceFailsInTheHandbookLikeItDoesInTheThesis() throws Exception {
    String first="第 1章  系统设计",second="第1 章  需求分析";
    Path file=documentWithTaskParagraphs(
        formattedHeading(first,32,"center",null,360,"auto","黑体","Times New Roman")+
        formattedHeading(second,32,"center",null,360,"auto","黑体","Times New Roman"));

    for(String heading:List.of(first,second)) {
      String location=line(file,heading).location();
      var spacing=headingFailures(file,0,location).stream()
          .filter(issue->issue.ruleCode().endsWith("HEAD-01-SPACING")).findFirst().orElseThrow();

      assertTrue(spacing.message().contains("请删除编号内部的空格"),spacing.message());
      assertTrue(spacing.message().contains("改为“第1章”"),spacing.message());
      assertTrue(spacing.message().endsWith("编号与标题文字之间保留 2 个普通空格。"),spacing.message());
    }
  }

  @Test void extraAndNonOrdinarySeparatorsAcrossWordRunsFailTheSameHeadingSpacingRules() throws Exception {
    record SpacingCase(int level,String text) {}
    List<SpacingCase> cases=new ArrayList<>();
    StringBuilder paragraphs=new StringBuilder();
    for(int level=1;level<=3;level++) {
      String number=level==1?"第1章":level==2?"1.1":"1.1.1";
      for(String separator:List.of(level==1?"   ":"  ","\t","\u3000","\u00a0","\u200b")) {
        String text=number+separator+"系统设计";
        cases.add(new SpacingCase(level,text));
        paragraphs.append(headingWithRuns(level,number,separator,"系统设计"));
      }
    }
    Path file=documentWithTaskParagraphs(paragraphs.toString());
    var issues=new HandbookInspector().inspect(file).materials().getFirst().issues();

    for(SpacingCase heading:cases) {
      String location=line(file,heading.text()).location();
      var failures=issues.stream().filter(issue->issue.location().equals(location)&&
          issue.ruleCode().endsWith("HEAD-0"+heading.level()+"-SPACING")).toList();

      assertEquals(1,failures.size(),"错误空白跨 run 时也必须保留一条标题间距问题："+heading+" / "+issues);
      assertEquals(HandbookResult.RuleStatus.FAIL,failures.getFirst().status());
      assertTrue(failures.getFirst().message().contains("请在编号后输入 "+(heading.level()==1?2:1)+" 个普通空格"),
          failures.getFirst().message());
      assertFalse(issues.stream().anyMatch(issue->issue.location().equals(location)&&
          issue.ruleCode().startsWith("HB-TASK-FORMAT-FAIL-")),
          "已识别标题不得再产生相冲突的正文格式批注："+heading);
    }
  }

  @Test void numberInternalWhitespaceAcrossWordRunsKeepsTheThesisCorrection() throws Exception {
    record InternalWhitespaceCase(int level,String[] fragments) {}
    List<InternalWhitespaceCase> cases=new ArrayList<>();
    cases.add(new InternalWhitespaceCase(1,new String[]{"第"," ","1","章","  ","系统设计"}));
    cases.add(new InternalWhitespaceCase(2,new String[]{"1"," ",".","1"," ","研究背景"}));
    cases.add(new InternalWhitespaceCase(3,new String[]{"1.","1"," ",".","1"," ","控制算法"}));
    for(int level=2;level<=3;level++) {
      for(String whitespace:List.of(" ","\u00a0","\u3000","\u200b","\t")) {
        for(String titleSeparator:List.of(" ","")) {
          cases.add(new InternalWhitespaceCase(level,new String[]{level==2?"1.":"1.1.",whitespace,"1",
              titleSeparator,level==2?"研究背景":"控制算法"}));
        }
      }
    }
    StringBuilder paragraphs=new StringBuilder();
    for(InternalWhitespaceCase heading:cases) paragraphs.append(headingWithRuns(heading.level(),heading.fragments()));
    Path file=documentWithTaskParagraphs(paragraphs.toString());
    var issues=new HandbookInspector().inspect(file).materials().getFirst().issues();

    for(InternalWhitespaceCase heading:cases) {
      String location=line(file,String.join("",heading.fragments())).location();
      String ruleId="HEAD-0"+heading.level()+"-SPACING";
      var failure=issues.stream().filter(issue->issue.location().equals(location)&&
          issue.ruleCode().endsWith(ruleId)).findFirst().orElseThrow(()->new AssertionError(issues.toString()));

      assertEquals(HandbookResult.RuleStatus.FAIL,failure.status());
      assertTrue(failure.message().contains("请删除编号内部的空格"),failure.message());
      assertTrue(failure.message().contains("改为“"+List.of("第1章","1.1","1.1.1").get(heading.level()-1)+"”"),
          failure.message());
    }
  }

  @Test void correctOneAndTwoOrdinarySpacesStillPassWhenNumbersAndSpacesUseSeparateWordRuns() throws Exception {
    String[][] fragments={
        {"第","1","章"," "," ","系统设计"},
        {"1",".","1"," ","研究背景"},
        {"1",".","1",".","1"," ","控制算法"}};
    StringBuilder paragraphs=new StringBuilder();
    for(int index=0;index<fragments.length;index++) paragraphs.append(headingWithRuns(index+1,fragments[index]));
    Path file=documentWithTaskParagraphs(paragraphs.toString());
    var issues=new HandbookInspector().inspect(file).materials().getFirst().issues();

    for(String[] runs:fragments) {
      String location=line(file,String.join("",runs)).location();
      assertFalse(issues.stream().anyMatch(issue->issue.location().equals(location)&&
          issue.ruleCode().contains("FORMAT-")&&issue.status()!=HandbookResult.RuleStatus.PASS),
          "正确的普通空格不能因 Word run 拆分而变成间距、字体或正文规则错误："+String.join("",runs)+" / "+issues);
    }
  }

  @Test void correctlyFormattedHeadingLevelsPassTheirDistinctThesisRules() throws Exception {
    String headings=formattedHeading("第1章  系统设计",32,"center",null,360,"auto","黑体","Times New Roman")+
        formattedHeading("1.1 研究背景",28,null,null,360,"auto","黑体","Times New Roman")+
        formattedHeading("1.1.1 控制算法",24,null,200,360,"auto","黑体","Times New Roman")+
        formattedHeading("（1）文献查询法",24,null,200,360,"auto","宋体","Times New Roman");
    Path file=documentWithTaskParagraphs(headings);
    var lines=new HandbookDocxReader().read(file).stream().flatMap(block->block.lines().stream()).toList();

    var issues=new HandbookInspector().inspect(file).materials().getFirst().issues();

    for(String heading:List.of("第1章  系统设计","1.1 研究背景","1.1.1 控制算法","（1）文献查询法")) {
      String location=lines.stream().filter(item->item.text().equals(heading)).findFirst().orElseThrow().location();
      assertFalse(issues.stream().anyMatch(issue->issue.location().equals(location)&&
          issue.ruleCode().contains("HEADING-")&&issue.status()==HandbookResult.RuleStatus.FAIL),
          "符合该层级规则的标题不应被错误标记："+heading+" / "+issues);
    }
  }

  @Test void chapterHeadingChecksTwoSpacesAlignmentFontAndSize() throws Exception {
    String markup=formattedHeading("第1章系统设计",24,"left",null,360,"auto","宋体","Arial");
    Path file=documentWithTaskParagraphs(markup);
    String location=line(file,"第1章系统设计").location();

    var issues=headingFailures(file,0,location);

    assertSeparateHeadingFailures(issues,location,4);
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals(
        "编号和标题直接连在一起，需要留 2 格。请在编号后输入 2 个普通空格，再写标题。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals("将一级标题段落设为居中。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals(
        "一级标题：中文改为黑体，字母和数字改为 Times New Roman。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals("一级标题：字号调整为三号（16 磅）。")),issues.toString());
  }

  @Test void thirdLevelHeadingChecksOneSpaceTwoCharacterIndentAndOneAndHalfSpacing() throws Exception {
    String markup=formattedHeading("1.1.1控制算法",20,null,0,240,"auto","宋体","Arial");
    Path file=documentWithTaskParagraphs(markup);
    String location=line(file,"1.1.1控制算法").location();

    var issues=headingFailures(file,0,location);

    assertSeparateHeadingFailures(issues,location,5);
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals(
        "编号和标题直接连在一起，需要留 1 格。请在编号后输入 1 个普通空格，再写标题。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals("三级标题：首行缩进调整为 2 字符。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().startsWith("该标题当前为")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals(
        "三级标题：中文改为黑体，字母和数字改为 Times New Roman。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals("三级标题：字号调整为小四号（12 磅）。")),issues.toString());
  }

  @Test void lowerHeadingChecksMarkerFontSizeIndentAndLineWithExistingComments() throws Exception {
    String markup=formattedHeading("(1)文献查询法",32,null,0,240,"auto","黑体","Arial");
    Path file=documentWithProposalParagraphs(markup);
    String location=line(file,"(1)文献查询法").location();

    var issues=headingFailures(file,1,location);

    assertSeparateHeadingFailures(issues,location,5);
    assertTrue(issues.stream().anyMatch(issue->issue.message().contains("当前标题编号使用了半角括号")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals(
        "三级以下标题：中文改为宋体，字母和数字改为 Times New Roman。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals("三级以下标题：字号调整为小四号。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals("三级以下标题：段落行距调整为 1.5 倍。")),issues.toString());
    assertTrue(issues.stream().anyMatch(issue->issue.message().equals("三级以下标题：首行缩进调整为 2 字符。")),issues.toString());
  }

  @Test void repeatedRunFailuresStayOnePerRuleAndEachHeadingKeepsDistinctIssueCodes() throws Exception {
    String first=formattedHeading("1.1.1 控制算法",20,null,0,240,"auto","宋体","Arial");
    String extraRun="<w:r><w:rPr><w:rFonts w:eastAsia=\"宋体\" w:ascii=\"Arial\" w:hAnsi=\"Arial\"/>"+
        "<w:sz w:val=\"20\"/></w:rPr><w:t>分析</w:t></w:r>";
    first=first.replace("</w:p>",extraRun+"</w:p>");
    String second=first.replace("1.1.1 控制算法","1.1.2 系统设计");
    Path file=documentWithTaskParagraphs(first+second);
    String firstLocation=line(file,"1.1.1 控制算法分析").location();
    String secondLocation=line(file,"1.1.2 系统设计分析").location();
    var failures=new HandbookInspector().inspect(file).materials().getFirst().issues().stream()
        .filter(issue->issue.ruleCode().contains("HEADING-FAIL-")).toList();

    assertSeparateHeadingFailures(failures.stream().filter(issue->issue.location().equals(firstLocation)).toList(),
        firstLocation,4);
    assertSeparateHeadingFailures(failures.stream().filter(issue->issue.location().equals(secondLocation)).toList(),
        secondLocation,4);
    assertEquals(8,failures.stream().map(HandbookResult.Issue::ruleCode).distinct().count(),
        "同一规则在不同标题失败时必须保留两条具有独立编号的问题");
  }

  @Test void datesAndNumberedModuleLabelsAreNotClassifiedAsThesisHeadings() throws Exception {
    Path file=documentWithTaskParagraphs(p("2026.12月完成系统设计")+p("1、按钮交互模块"));
    var lines=new HandbookDocxReader().read(file).stream().flatMap(block->block.lines().stream()).toList();
    var issues=new HandbookInspector().inspect(file).materials().getFirst().issues();

    for(String text:List.of("2026.12月完成系统设计","1、按钮交互模块")) {
      String location=lines.stream().filter(item->item.text().equals(text)).findFirst().orElseThrow().location();
      assertFalse(issues.stream().anyMatch(issue->issue.location().equals(location)&&
          issue.ruleCode().contains("HEADING-")),text+" 被误判为论文章标题："+issues);
    }
  }

  @Test void referenceHeadingAndTemplateLabelsKeepTheirExistingOwnership() throws Exception {
    Path file=documentWithProposalParagraphs("<w:p><w:r><w:t>3.2 参考文献</w:t></w:r></w:p>"+
        p("[1] 示例文献."));
    List<HandbookResult.Issue> issues=new HandbookInspector().inspect(file).materials().stream()
        .flatMap(material->material.issues().stream()).toList();
    String location=line(file,"3.2 参考文献").location();

    assertTrue(issues.stream().anyMatch(issue->issue.ruleCode().startsWith("REF-")),issues.toString());
    assertFalse(issues.stream().anyMatch(issue->issue.location().equals(location)&&
        issue.ruleCode().contains("HEADING-")),issues.toString());
    assertFalse(issues.stream().anyMatch(issue->issue.location().contains("任务书 / 一、研究的主要内容")
        && issue.ruleCode().contains("HEADING-")),issues.toString());
  }

  @Test void headingNumberedListDoesNotBecomeAThesisChapterHeading() throws Exception {
    Path file=documentWithTaskParagraphs(p("1、按钮交互模块"));
    String location=line(file,"1、按钮交互模块").location();

    assertFalse(new HandbookInspector().inspect(file).materials().getFirst().issues().stream()
        .anyMatch(issue->issue.location().equals(location)&&issue.ruleCode().contains("HEADING-")));
  }

  @Test void readerPreservesTabAndManualBreakInsteadOfTreatingThemAsOrdinarySpaces() throws Exception {
    Path file=documentWithTaskParagraphs("<w:p><w:r><w:t>1.1</w:t><w:tab/></w:r>"+
        "<w:r><w:br/><w:t>标题</w:t><w:cr/></w:r></w:p>");

    assertEquals("1.1\t\n标题\r",line(file,"1.1\t\n标题\r").text());
  }

  @Test void readerResolvesHeadingStyleIdentityOutlineAndAlignmentByInheritance() throws Exception {
    String styles=defaultStyles().replace("</w:styles>",
        "<w:style w:type=\"paragraph\" w:styleId=\"BaseHeading\"><w:pPr>"+
        "<w:jc w:val=\"right\"/><w:outlineLvl w:val=\"0\"/></w:pPr></w:style>"+
        "<w:style w:type=\"paragraph\" w:styleId=\"Heading2\"><w:name w:val=\"heading 2\"/>"+
        "<w:basedOn w:val=\"BaseHeading\"/><w:pPr><w:outlineLvl w:val=\"1\"/></w:pPr></w:style></w:styles>");
    String paragraph="<w:p><w:pPr><w:pStyle w:val=\"Heading2\"/><w:jc w:val=\"center\"/>"+
        "</w:pPr><w:r><w:t>2.1 标题</w:t></w:r></w:p>";
    Path file=documentWithTaskParagraphs(paragraph,styles);

    var evidence=line(file,"2.1 标题").formatting();

    assertEquals("Heading2",evidence.paragraphStyleId());
    assertEquals("heading 2",evidence.paragraphStyleName());
    assertEquals(1,evidence.outlineLevel());
    assertEquals("center",evidence.alignment());
  }

  @Test void outlineHeadingCanBeClassifiedWithResolvedAutomaticNumberingEvidence() throws Exception {
    String paragraph="<w:p><w:pPr><w:outlineLvl w:val=\"0\"/><w:numPr><w:ilvl w:val=\"0\"/>"+
        "<w:numId w:val=\"7\"/></w:numPr></w:pPr><w:r><w:t>设计目标</w:t></w:r></w:p>";
    String numbering="<w:numbering xmlns:w=\""+HandbookDocxReader.W+"\"><w:abstractNum w:abstractNumId=\"0\">"+
        "<w:multiLevelType w:val=\"singleLevel\"/><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/>"+
        "<w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1\"/><w:suff w:val=\"space\"/>"+
        "</w:lvl></w:abstractNum><w:num w:numId=\"7\"><w:abstractNumId w:val=\"0\"/>"+
        "</w:num></w:numbering>";
    Path file=documentWithTaskParagraphs(paragraph,defaultStyles(),numbering);
    var line=line(file,"设计目标");

    assertTrue(line.numbering().automatic());
    assertEquals("1",line.numbering().label());
    var issues=new HandbookInspector().inspect(file).materials().getFirst().issues().stream()
        .filter(issue->issue.location().equals(line.location())).toList();
    var numberingIssue=issues.stream().filter(issue->issue.ruleCode().contains("HEADING-FAIL-")&&
        issue.message().contains("取消该段的编号或多级列表，再手动输入原序号")).findFirst()
        .orElseThrow(()->new AssertionError(issues.toString()));
    assertEquals(HandbookResult.RuleStatus.FAIL,numberingIssue.status());
    assertTrue(numberingIssue.ruleCode().matches(
        "HB-TASK-FORMAT-HEADING-FAIL-\\d{4}-NUMBERING-01"),numberingIssue.ruleCode());
    assertTrue(numberingIssue.message().contains("取消该段的编号或多级列表，再手动输入原序号"),
        numberingIssue.message());
    assertFalse(numberingIssue.message().contains("标题序数后留"),
        "an automatic number must not be presented as having passed the literal spacing rule");
  }

  @Test void headingWithUnresolvedAutomaticNumberingIsReviewedInsteadOfPassingSpacing() throws Exception {
    String paragraph="<w:p><w:pPr><w:outlineLvl w:val=\"0\"/><w:numPr><w:ilvl w:val=\"0\"/>"+
        "<w:numId w:val=\"7\"/></w:numPr></w:pPr><w:r><w:t>设计目标</w:t></w:r></w:p>";
    Path file=documentWithTaskParagraphs(paragraph);
    var line=line(file,"设计目标");

    var issue=new HandbookInspector().inspect(file).materials().getFirst().issues().stream()
        .filter(item->item.location().equals(line.location())&&item.ruleCode().contains("HEADING-REVIEW-"))
        .findFirst().orElseThrow();

    assertEquals(HandbookResult.RuleStatus.REVIEW,issue.status());
    assertTrue(issue.message().contains("暂无法确认此处是否使用自动编号"),issue.message());
    assertFalse(issue.message().contains("标题序数后留"),
        "uncertain numbering cannot be represented as a spacing pass");
  }

  private static List<HandbookResult.Issue> headingFailures(Path file,int material,String location) {
    return new HandbookInspector().inspect(file).materials().get(material).issues().stream()
        .filter(issue->issue.location().equals(location)&&issue.ruleCode().contains("HEADING-FAIL-"))
        .toList();
  }

  private static void assertSeparateHeadingFailures(List<HandbookResult.Issue> issues,String location,int expected) {
    assertEquals(expected,issues.size(),"同一标题的不同格式错误必须分别保留："+issues);
    assertEquals(expected,issues.stream().map(HandbookResult.Issue::ruleCode).distinct().count(),
        "每条格式错误必须有独立规则码");
    assertEquals(expected,issues.stream().map(HandbookResult.Issue::message).distinct().count(),
        "同一规则在多个 run 上失败时不能重复生成相同批注");
    assertTrue(issues.stream().allMatch(issue->issue.status()==HandbookResult.RuleStatus.FAIL&&
        issue.location().equals(location)),"所有失败项必须保留原标题位置");
    for(HandbookResult.Issue issue:issues) {
      String ruleId=headingRuleId(issue.ruleName());
      assertTrue(issue.ruleCode().matches("HB-(TASK|PROP)-FORMAT-HEADING-FAIL-\\d{4}-[A-Z0-9-]+"),
          "标题批注规则码必须保留标题序号并附上底层规则 ID："+issue.ruleCode());
      assertTrue(issue.ruleCode().endsWith("-"+ruleId),
          "规则码后缀必须唯一指向这条批注对应的论文规则："+issue);
    }
    assertTrue(issues.stream().noneMatch(issue->issue.message().contains("\n")||issue.message().contains("\r")),
        "不同规则的建议不能再合并进同一条批注");
  }

  private static String headingRuleId(String ruleName) {
    return switch(ruleName) {
      case "一级标题对齐" -> "HEAD-01-ALIGNMENT";
      case "一级标题编号空格" -> "HEAD-01-SPACING";
      case "二级标题编号空格" -> "HEAD-02-SPACING";
      case "三级标题编号空格" -> "HEAD-03-SPACING";
      case "三级标题缩进" -> "HEAD-03-INDENT";
      case "三级以下标题字体" -> "HEAD-05-FONT";
      case "三级以下标题编号" -> "HEAD-05-MARKER";
      case "三级以下标题字号" -> "HEAD-05-SIZE";
      case "三级以下标题行距" -> "HEAD-05-LINE";
      case "三级以下标题缩进" -> "HEAD-05-INDENT";
      case "标题字体" -> "HEADING-FONT";
      case "标题字号" -> "HEADING-SIZE";
      case "标题行距" -> "HEADING-LINE";
      case "自动编号" -> "NUMBERING-01";
      default -> throw new AssertionError("未登记的标题格式规则名称："+ruleName);
    };
  }

  private Path documentWithTaskParagraphs(String bodyParagraphs) throws IOException {
    return documentWithTaskParagraphs(bodyParagraphs,defaultStyles());
  }

  private Path documentWithTaskParagraphs(String bodyParagraphs,String styles) throws IOException {
    return documentWithTaskParagraphs(bodyParagraphs,styles,null);
  }

  private Path documentWithTaskParagraphs(String bodyParagraphs,String styles,String numbering) throws IOException {
    return writeDocument(task("测试系统").replace(p("开展系统设计"),bodyParagraphs),proposal("测试系统"),styles,numbering);
  }

  private Path documentWithProposalParagraphs(String bodyParagraphs) throws IOException {
    return writeDocument(task("测试系统"),proposal("测试系统").replace(p("实现系统"),bodyParagraphs),defaultStyles(),null);
  }

  private Path writeDocument(String taskMarkup,String proposalMarkup,String styles) throws IOException {
    return writeDocument(taskMarkup,proposalMarkup,styles,null);
  }

  private Path writeDocument(String taskMarkup,String proposalMarkup,String styles,String numbering) throws IOException {
    String xml="<w:document xmlns:w=\""+HandbookDocxReader.W+"\"><w:body>"+taskMarkup+proposalMarkup+
        "<w:sectPr/></w:body></w:document>";
    Path path=Files.createTempFile(directory,"heading-rules-",".docx");
    try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(path))) {
      entry(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"+
          "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"+
          "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"+
          (numbering==null?"":"<Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>")+
          "</Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+
          "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
      if(numbering!=null) entry(zip,"word/_rels/document.xml.rels",
          "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+
          "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" Target=\"numbering.xml\"/></Relationships>");
      entry(zip,"word/document.xml",xml);
      entry(zip,"word/styles.xml",styles);
      if(numbering!=null) entry(zip,"word/numbering.xml",numbering);
    }
    return path;
  }

  private static HandbookDocxReader.Line line(Path path,String text) {
    return new HandbookDocxReader().read(path).stream().flatMap(block->block.lines().stream())
        .filter(line->line.text().equals(text)).findFirst().orElseThrow();
  }

  private static String formattedHeading(String text,int size,String alignment,Integer firstLineChars,
      int line,String lineRule,String eastAsiaFont,String latinFont) {
    String paragraphProperties=(alignment==null?"":"<w:jc w:val=\""+alignment+"\"/>")+(
        firstLineChars==null?"":"<w:ind w:firstLineChars=\""+firstLineChars+"\"/>")+(
        line<0?"":"<w:spacing w:line=\""+line+"\" w:lineRule=\""+lineRule+"\"/>");
    return "<w:p><w:pPr>"+paragraphProperties+"</w:pPr><w:r><w:rPr><w:rFonts w:eastAsia=\""+
        eastAsiaFont+"\" w:ascii=\""+latinFont+"\" w:hAnsi=\""+latinFont+"\"/><w:sz w:val=\""+
        size+"\"/></w:rPr><w:t xml:space=\"preserve\">"+text+"</w:t></w:r></w:p>";
  }

  private static String headingWithRuns(int level,String... fragments) {
    int size=level==1?32:level==2?28:24;
    String properties=(level==1?"<w:jc w:val=\"center\"/>":"")+
        (level==3?"<w:ind w:firstLineChars=\"200\"/>":"")+"<w:spacing w:line=\"360\" w:lineRule=\"auto\"/>";
    StringBuilder paragraph=new StringBuilder("<w:p><w:pPr>"+properties+"</w:pPr>");
    for(String fragment:fragments) paragraph.append("<w:r><w:rPr><w:rFonts w:eastAsia=\"黑体\" "+
        "w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\"/><w:sz w:val=\""+size+
        "\"/></w:rPr><w:t xml:space=\"preserve\">").append(fragment.replace("\t",
            "</w:t><w:tab/><w:t xml:space=\"preserve\">"))
        .append("</w:t></w:r>");
    return paragraph.append("</w:p>").toString();
  }
}
