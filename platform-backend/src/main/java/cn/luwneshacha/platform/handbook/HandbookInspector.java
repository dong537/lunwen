package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.*;
import cn.luwneshacha.thesis.document.ParagraphFormatting;
import cn.luwneshacha.thesis.document.HeadingFormatting;
import cn.luwneshacha.thesis.document.ReferenceEntryModel;
import cn.luwneshacha.thesis.document.ReferenceEntryParser;
import cn.luwneshacha.thesis.document.ReferenceParseResult;
import cn.luwneshacha.thesis.document.ReferenceTextEvidence;
import cn.luwneshacha.thesis.document.RunModel;
import cn.luwneshacha.thesis.document.SourceAddress;
import cn.luwneshacha.thesis.report.AutomaticNumberingComments;
import cn.luwneshacha.thesis.report.BodyFormatComments;
import cn.luwneshacha.thesis.report.CitationFormatComments;
import cn.luwneshacha.thesis.report.ReferenceRuleComments;
import cn.luwneshacha.thesis.report.HeadingRuleComments;
import cn.luwneshacha.thesis.rules.CheckResult;
import cn.luwneshacha.thesis.rules.CitationFormatChecker;
import cn.luwneshacha.thesis.rules.Applicability;
import cn.luwneshacha.thesis.rules.ExecutionStatus;
import cn.luwneshacha.thesis.rules.Judgement;
import cn.luwneshacha.thesis.rules.ParagraphFormatChecker;
import cn.luwneshacha.thesis.rules.ReferenceAuditResult;
import cn.luwneshacha.thesis.rules.ReferenceRules;
import cn.luwneshacha.thesis.rules.HeadingRules;
import cn.luwneshacha.thesis.rules.RuleSet;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.springframework.stereotype.Component;

@Component
public class HandbookInspector {
  private static final List<String> BOUNDARIES=List.of("任务书","开题报告","中期检查表","指导记录","指导教师评语",
      "评阅教师评语","答辩记录表","答辩小组评语","成绩汇总表");
  private static final String[] TASK={"研究的主要内容","涉及的知识和基本要求","预期目标","进度安排"};
  private static final String[] PROPOSAL={"文献综述","拟采取的研究方法及技术路线","预期结果"};
  private static final String LABEL_NUMBER_PREFIX="(?:(?:[一二三四五六七八九十]+[、.]|[0-9]+(?:\\.[0-9]+)*[、.]?))?";
  private static final ParagraphFormatChecker FORMAT_CHECKER=new ParagraphFormatChecker();
  private static final CitationFormatChecker CITATION_FORMAT_CHECKER=new CitationFormatChecker();
  private static final HeadingRules HEADING_RULES=new HeadingRules(FORMAT_CHECKER);
  private static final RuleSet BODY_RULES=RuleSet.schoolV1();
  private static final RuleSet REFERENCE_RULES=RuleSet.schoolV1();
  private static final ReferenceEntryParser REFERENCE_PARSER=new ReferenceEntryParser();
  private final HandbookDocxReader reader=new HandbookDocxReader();
  public void validate(Path file) { reader.read(file); }
  public HandbookResult inspect(Path file) {
    var blocks=reader.read(file);
    Map<String,List<Integer>> candidates=new HashMap<>();
    for(int i=0;i<blocks.size();i++) {
      active();
      var block=blocks.get(i);
      if(block.table() || block.tocField() || block.style().toLowerCase(Locale.ROOT).startsWith("toc")) continue;
      String normalized=normalize(block.text());
      for(String title:BOUNDARIES) {
        if(normalized.matches("(?:山东石油化工学院)?(?:本科生)?(?:毕业设计\\(论文\\))?"+title) &&
            (title.equals("任务书") || title.equals("开题报告") ? formAfter(blocks,i,title)>=0 : true))
          candidates.computeIfAbsent(title,key->new ArrayList<>()).add(i);
      }
    }
    var task=check(MaterialType.TASK_ASSIGNMENT,"任务书",TASK,blocks,candidates);
    var proposal=check(MaterialType.PROPOSAL,"开题报告",PROPOSAL,blocks,candidates);
    if(task.recognition()==Recognition.FOUND && proposal.recognition()==Recognition.FOUND) {
      FieldValue taskField=title(lines(blocks,candidates.get("任务书").getFirst(),candidates));
      FieldValue proposalField=title(lines(blocks,candidates.get("开题报告").getFirst(),candidates));
      String taskTitle=taskField.text(),proposalTitle=proposalField.text();
      if(!taskField.uncertain() && !proposalField.uncertain() && !taskTitle.isBlank() && !proposalTitle.isBlank()) {
        List<Issue> issues=new ArrayList<>(proposal.issues());
        boolean same=normalize(taskTitle).equals(normalize(proposalTitle));
        issues.add(new Issue("HB-CROSS-01","任务书与开题报告题目一致",same?RuleStatus.PASS:RuleStatus.FAIL,
            same?"两项材料的论文题目一致":"任务书与开题报告中的论文题目不一致","开题报告 / 论文题目"));
        proposal=material(proposal.type(),proposal.name(),issues);
      }
    }
    List<Material> materials=List.of(task,proposal);
    int problems=materials.stream().map(Material::problemCount).filter(Objects::nonNull).mapToInt(Integer::intValue).sum();
    int reviews=(int)materials.stream().flatMap(m->m.issues().stream()).filter(i->i.status()==RuleStatus.REVIEW).count();
    Overall overall=materials.stream().anyMatch(m->m.recognition()!=Recognition.FOUND)?Overall.INCOMPLETE:
        problems>0?Overall.HAS_ISSUES:Overall.NO_ISSUES_IN_CHECKED_SCOPE;
    return new HandbookResult(HandbookResult.SCHEMA_VERSION,HandbookResult.CURRENT_RULESET_VERSION,
        overall,problems,reviews,materials);
  }
  private Material check(MaterialType type,String name,String[] sections,List<HandbookDocxReader.Block> blocks,Map<String,List<Integer>> candidates) {
    List<Integer> positions=candidates.getOrDefault(name,List.of());
    if(positions.size()!=1) return new Material(type,name,positions.isEmpty()?Recognition.NOT_FOUND:Recognition.AMBIGUOUS,
        Coverage.UNAVAILABLE,null,List.of(new Issue("HB-STRUCTURE","材料识别",RuleStatus.REVIEW,
        positions.isEmpty()?"未在正文识别到"+name+"，无法执行该材料检查":"正文中存在多个"+name+"标题，无法确定检查范围",name)));
    var lines=lines(blocks,positions.getFirst(),candidates);
    List<Issue> issues=new ArrayList<>();
    List<BodyLine> body=new ArrayList<>();
    String prefix=type==MaterialType.TASK_ASSIGNMENT?"HB-TASK-":"HB-PROP-";
    FieldValue title=title(lines);
    issues.add(new Issue(prefix+"01","论文题目",title.uncertain()?RuleStatus.REVIEW:title.text().isBlank()?RuleStatus.FAIL:RuleStatus.PASS,
        title.uncertain()?"论文题目字段重复或含无法解析的内容，无法确认唯一题目":title.text().isBlank()?"论文题目不能为空":"已填写",name+" / 论文题目"));
    for(int s=0;s<sections.length;s++) {
      active();
      String section=sections[s];
      List<Integer> found=new ArrayList<>();
      List<Integer> headingLabelFallbacks=new ArrayList<>();
      for(int i=0;i<lines.size();i++) if(matchesLabel(lines.get(i).text(),section)) {
        if(isHeadingFieldCandidate(lines.get(i),section) || isDottedNumberSectionLabel(lines.get(i),section))
          headingLabelFallbacks.add(i);
        else found.add(i);
      }
      if(found.isEmpty()) found.addAll(headingLabelFallbacks);
      String code=prefix+String.format("%02d",s+2);
      if(found.size()!=1) {
        issues.add(new Issue(code,section,found.isEmpty()?RuleStatus.FAIL:RuleStatus.REVIEW,
            found.isEmpty()?"未找到样本结构中的“"+section+"”小节":"该小节标签重复，内容范围无法确认",name+" / "+section));
        continue;
      }
      int start=found.getFirst();
      FieldValue content=value(lines,start,section,false);
      issues.add(new Issue(code,section,!content.text().isBlank()?RuleStatus.PASS:content.uncertain()?RuleStatus.REVIEW:RuleStatus.FAIL,
          !content.text().isBlank()?"已填写小节内容":content.uncertain()?"小节含图片或无法解析的对象，无法自动确认其内容":"该小节未填写正文内容",lines.get(start).location()));
      body.addAll(contentLines(lines,start,section,false));
    }
    List<String> signers=type==MaterialType.TASK_ASSIGNMENT?List.of("学生","指导教师","系主任"):List.of("学生","指导教师");
    for(String signer:signers) issues.add(signatureIssue(lines,prefix,name,signer));
    if(type==MaterialType.PROPOSAL) {
      List<Integer> found=new ArrayList<>();
      for(int i=0;i<lines.size();i++) if(matchesLabel(lines.get(i).text(),"指导教师意见")) found.add(i);
      FieldValue opinion=found.size()==1?value(lines,found.getFirst(),"指导教师意见",false):new FieldValue("",found.size()>1);
      issues.add(new Issue(prefix+"06","指导教师意见",opinion.uncertain()?RuleStatus.REVIEW:opinion.text().isBlank()?RuleStatus.FAIL:RuleStatus.PASS,
          opinion.uncertain()?"指导教师意见重复或含图片及无法解析的对象，无法自动确认":opinion.text().isBlank()?"指导教师意见不能为空":"已填写",name+" / 指导教师意见"));
      if(found.size()==1) body.addAll(contentLines(lines,found.getFirst(),"指导教师意见",false));
    }
    ReferenceInspection referenceInspection=null;
    if(type==MaterialType.PROPOSAL) {
      HandbookDocxReader.Line proposalHeading=blocks.get(positions.getFirst()).lines().getFirst();
      referenceInspection=inspectReferences(lines,proposalHeading);
      Set<String> referenceLocations=referenceInspection.entries().stream()
          .map(HandbookDocxReader.Line::location).collect(java.util.stream.Collectors.toSet());
      body.removeIf(bodyLine->referenceLocations.contains(bodyLine.line().location()));
    }
    List<BodyLine> numberingCandidates=new ArrayList<>(body);
    if(referenceInspection!=null) numberingCandidates.addAll(referenceInspection.entries().stream()
        .map(line->new BodyLine(line,line.text(),0)).toList());
    issues.addAll(automaticNumberingIssues(type,numberingCandidates));
    issues.addAll(formatIssues(type,body));
    if(referenceInspection!=null) issues.addAll(referenceInspection.issues());
    return material(type,name,issues);
  }
  private static Material material(MaterialType type,String name,List<Issue> issues) {
    return new Material(type,name,Recognition.FOUND,Coverage.CHECKED,(int)issues.stream().filter(i->i.status()==RuleStatus.FAIL).count(),issues);
  }
  private static List<HandbookDocxReader.Line> lines(List<HandbookDocxReader.Block> blocks,int start,Map<String,List<Integer>> candidates) {
    int end=candidates.values().stream().flatMap(Collection::stream).filter(i->i>start).min(Integer::compareTo).orElse(blocks.size());
    List<HandbookDocxReader.Line> result=new ArrayList<>();
    for(var block:blocks.subList(start+1,end)) if(block.table()) result.addAll(block.lines());
    return List.copyOf(result);
  }
  private record FieldValue(String text,boolean uncertain) {}
  private record BodyLine(HandbookDocxReader.Line line,String text,int prefixLength) {}
  private record ReferenceSection(HandbookDocxReader.Line heading,List<HandbookDocxReader.Line> entries) {}
  private record ReferenceInspection(List<Issue> issues,List<HandbookDocxReader.Line> entries) {}

  private static final java.util.regex.Pattern SIGNATURE_DATE=java.util.regex.Pattern.compile(
      "日期[:：]?|\\d{2,4}年\\d{0,2}月\\d{0,2}日|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|年月日");
  private record SignatureLabel(int line,int end) {}
  private static Issue signatureIssue(List<HandbookDocxReader.Line> lines,String prefix,String material,String signer) {
    String code=prefix+"SIGN-"+(signer.equals("学生")?"STUDENT":signer.equals("系主任")?"DIRECTOR":"TEACHER");
    String name=signer+"签名字段";
    var pattern=java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}])"+
        java.util.regex.Pattern.quote(signer)+"\\(签名\\)[:：]?");
    List<SignatureLabel> labels=new ArrayList<>();
    for(int index=0;index<lines.size();index++) {
      active();
      var match=pattern.matcher(normalize(lines.get(index).text()));
      while(match.find()) labels.add(new SignatureLabel(index,match.end()));
    }
    if(labels.isEmpty()) return new Issue(code,name,RuleStatus.FAIL,"缺少"+signer+"签名字段",material+" / "+signer+"签名");
    var label=labels.getFirst();
    var first=lines.get(label.line());
    if(labels.size()!=1) return new Issue(code,name,RuleStatus.REVIEW,"签名字段重复，无法确认唯一填写位置",first.location());
    String firstText=normalize(first.text());
    if(firstText.indexOf("(签名)")!=firstText.lastIndexOf("(签名)"))
      return new Issue(code,name,RuleStatus.REVIEW,"多个签名字段位于同一段落，无法将填写内容唯一归属",first.location());

    boolean image=false,text=false,unknown=false;
    int index=label.line();
    String rightCell=rightCell(first.cell());
    boolean inRightCell=false;
    while(index<lines.size()) {
      active();
      var line=lines.get(index);
      if(!line.cell().equals(first.cell())) {
        if(!inRightCell && line.row().equals(first.row()) && line.cell().equals(rightCell)) inRightCell=true;
        else if(!inRightCell || !line.cell().equals(rightCell)) break;
      }
      String value=normalize(line.text());
      if(index==label.line()) value=value.substring(label.end());
      else if(isLabel(value) || isReferenceHeading(value) || SIGNATURE_DATE.matcher(value).find()) {
        break;
      }
      var date=SIGNATURE_DATE.matcher(value);
      boolean dateOnLine=date.find();
      if(dateOnLine) value=value.substring(0,date.start());
      text|=value.codePoints().anyMatch(Character::isLetter);
      image|=line.embeddedImage() && !dateOnLine;
      unknown|=line.unresolved() || line.drawing() && (!line.embeddedImage() || dateOnLine);
      index++;
      if(dateOnLine) break;
    }
    RuleStatus status=image || text?RuleStatus.PASS:unknown?RuleStatus.REVIEW:RuleStatus.FAIL;
    String message=image?"已识别"+signer+"签名字段，填写位置含图片":text?"已识别"+signer+"签名字段，填写位置含文字":
        unknown?"签名填写位置含无法解析或无法归属的对象，无法确认是否填写":"未填写"+signer+"签名字段";
    return new Issue(code,name,status,message,first.location());
  }
  private static String rightCell(String cell) {
    var column=java.util.regex.Pattern.compile("^(.*第 )(\\d+)( 格)$").matcher(cell);
    return column.matches()?column.group(1)+(Integer.parseInt(column.group(2))+1)+column.group(3):"";
  }

  private static List<BodyLine> contentLines(List<HandbookDocxReader.Line> lines,int start,String label,boolean sameRow) {
    var first=lines.get(start);
    List<BodyLine> result=new ArrayList<>();
    for(int i=start;i<lines.size();i++) {
      active();
      var line=lines.get(i);
      if(i>start && (!(sameRow?first.row().equals(line.row()):first.cell().equals(line.cell())) ||
          isLabel(line.text()) && !isHeadingFieldCandidate(line,label) &&
              !isDottedNumberSectionLabel(line,label) || isReferenceHeading(line.text()))) break;
      boolean headingFieldCandidate=isHeadingFieldCandidate(line,label);
      int prefix=!headingFieldCandidate && (i==start || isDottedNumberSectionLabel(line,label))
          ?fieldPrefixLength(line.text(),label):0;
      String content=line.text().substring(Math.min(prefix,line.text().length()));
      if(!normalize(content).isBlank()) result.add(new BodyLine(line,content,prefix));
    }
    return List.copyOf(result);
  }

  private static boolean isHeadingFieldCandidate(HandbookDocxReader.Line line) {
    return Arrays.stream(TASK).anyMatch(label->isHeadingFieldCandidate(line,label)) ||
        Arrays.stream(PROPOSAL).anyMatch(label->isHeadingFieldCandidate(line,label));
  }

  private static boolean isHeadingFieldCandidate(HandbookDocxReader.Line line,String label) {
    int prefix=fieldPrefixLength(line.text(),label);
    if(prefix==0) return false;
    var candidate=new BodyLine(line,line.text(),0);
    HeadingFormatting evidence=headingEvidence(candidate);
    return HEADING_RULES.headingLevel(evidence)>0 || HEADING_RULES.isLowerHeading(line.text()) ||
        isUnresolvedAutomaticHeading(line);
  }

  private static boolean isDottedNumberSectionLabel(HandbookDocxReader.Line line,String label) {
    return fieldPrefixLength(line.text(),label)>0 &&
        Normalizer.normalize(line.text(),Normalizer.Form.NFKC)
            .replaceAll("[\\s\\u00a0\\u3000\\u200b\\ufeff]", "")
            .matches("^\\d+(?:\\.\\d+){1,2}.*$");
  }

  private static boolean isHeadingFieldLabel(HandbookDocxReader.Line line,String label) {
    int prefix=fieldPrefixLength(line.text(),label);
    return prefix>0 && normalize(line.text().substring(prefix)).isBlank() &&
        isHeadingFieldCandidate(line,label);
  }

  private static int fieldPrefixLength(String raw,String label) {
    StringBuilder normalized=new StringBuilder();List<Integer> rawEnds=new ArrayList<>();
    for(int offset=0;offset<raw.length();) {
      int codePoint=raw.codePointAt(offset),end=offset+Character.charCount(codePoint);
      String unit=Normalizer.normalize(new String(Character.toChars(codePoint)),Normalizer.Form.NFKC);
      for(int i=0;i<unit.length();) {
        int mapped=unit.codePointAt(i);
        if(!Character.isWhitespace(mapped) && !Character.isSpaceChar(mapped) && mapped!=0x200b && mapped!=0xfeff) {
          normalized.appendCodePoint(mapped);
          for(int n=0;n<Character.charCount(mapped);n++) rawEnds.add(end);
        }
        i+=Character.charCount(mapped);
      }
      offset=end;
    }
    var matcher=java.util.regex.Pattern.compile("^"+labelExpression(label)+"[:：]?").matcher(normalized);
    if(!matcher.find() || matcher.end()==0) return 0;
    return rawEnds.get(matcher.end()-1);
  }

  private static List<Issue> formatIssues(MaterialType type,List<BodyLine> body) {
    String prefix=type==MaterialType.TASK_ASSIGNMENT?"HB-TASK-FORMAT-":"HB-PROP-FORMAT-";
    List<Issue> issues=new ArrayList<>();
    Set<String> seen=new HashSet<>();
    int paragraphNumber=0;
    int headingNumber=0;
    for(BodyLine bodyLine:body) {
      active();
      var line=bodyLine.line();
      if(!seen.add(line.location())) continue;
      paragraphNumber++;
      String suffix=String.format(Locale.ROOT,"%04d",paragraphNumber);
      HeadingFormatting heading=headingEvidence(bodyLine);
      int headingLevel=HEADING_RULES.headingLevel(heading);
      boolean headingCandidate=headingLevel>0 || HEADING_RULES.isLowerHeading(bodyLine.text())
          || isUnresolvedAutomaticHeading(line);
      if(headingCandidate) {
        headingNumber++;
        if(line.formatting()==null || line.source()==null) {
          issues.add(new Issue(prefix+"HEADING-REVIEW-"+
              String.format(Locale.ROOT,"%04d",headingNumber),"标题格式证据",RuleStatus.REVIEW,
              "标题格式或原始段落证据不足，无法按论文标题规则判定",line.location()));
          continue;
        }
        List<CheckResult> headingResults=HEADING_RULES.check(heading,BODY_RULES);
        LinkedHashMap<String,String> headingFailures=new LinkedHashMap<>();
        LinkedHashMap<String,String> headingReviews=new LinkedHashMap<>();
        for(CheckResult result:headingResults) {
          if(result.judgement()==Judgement.FAIL) {
            String suggestion=HeadingRuleComments.suggestion(result);
            if(suggestion!=null && !suggestion.isBlank())
              headingFailures.putIfAbsent(result.ruleId(),suggestion);
          } else if(result.judgement()==Judgement.REVIEW) {
            headingReviews.putIfAbsent(result.ruleId(),headingReviewSummary(result.ruleId()));
          }
        }
        CheckResult numberingResult=headingNumberingResult(line);
        if(numberingResult!=null) {
          if(numberingResult.judgement()==Judgement.FAIL) {
            String suggestion=AutomaticNumberingComments.suggestion(numberingResult);
            if(suggestion!=null && !suggestion.isBlank())
              headingFailures.putIfAbsent(numberingResult.ruleId(),suggestion);
          } else if(numberingResult.judgement()==Judgement.REVIEW) {
            headingReviews.putIfAbsent(numberingResult.ruleId(),AutomaticNumberingComments.reason(numberingResult)
                +"；"+AutomaticNumberingComments.suggestion(numberingResult));
          }
        }
        String headingSuffix=String.format(Locale.ROOT,"%04d",headingNumber);
        for(var failure:headingFailures.entrySet()) {
          String ruleName=AutomaticNumberingComments.handles(failure.getKey())
              ?AutomaticNumberingComments.name(failure.getKey()):HeadingRuleComments.ruleName(failure.getKey());
          issues.add(new Issue(prefix+"HEADING-FAIL-"+headingSuffix+"-"+failure.getKey(),
              ruleName==null?"标题格式":ruleName,RuleStatus.FAIL,failure.getValue(),line.location()));
        }
        if(!headingReviews.isEmpty()) {
          String firstRule=headingReviews.keySet().iterator().next();
          String ruleName=AutomaticNumberingComments.handles(firstRule)
              ?AutomaticNumberingComments.name(firstRule):HeadingRuleComments.ruleName(firstRule);
          issues.add(new Issue(prefix+"HEADING-REVIEW-"+String.format(Locale.ROOT,"%04d",headingNumber),
              ruleName==null?"标题格式证据":ruleName,RuleStatus.REVIEW,
              String.join("；",headingReviews.values()),line.location()));
        }
        continue;
      }
      if(line.formatting()==null || line.source()==null) {
        issues.add(new Issue(prefix+"REVIEW-"+suffix,"正文格式证据",RuleStatus.REVIEW,
            "正文格式或源段落证据不足，无法按论文正文规则判定",line.location()));
        continue;
      }
      List<CheckResult> results=assess(bodyLine);
      LinkedHashMap<String,String> suggestions=new LinkedHashMap<>();
      for(CheckResult result:results) if(result.judgement()==Judgement.FAIL) {
        String suggestion="CITE-01".equals(result.ruleId())
            ?CitationFormatComments.wordComment(result):BodyFormatComments.suggestion(result);
        suggestions.putIfAbsent(result.ruleId(),suggestion);
      }
      for(var failure:suggestions.entrySet())
        issues.add(new Issue(prefix+"FAIL-"+suffix+"-"+failure.getKey(),bodyFormatRuleName(failure.getKey()),
            RuleStatus.FAIL,failure.getValue(),line.location()));
      LinkedHashMap<String,String> reviews=new LinkedHashMap<>();
      for(CheckResult result:results) if(result.judgement()==Judgement.REVIEW)
        reviews.putIfAbsent(result.ruleId(),reviewSummary(result));
      if(!reviews.isEmpty())
        issues.add(new Issue(prefix+"REVIEW-"+suffix,"正文格式证据",RuleStatus.REVIEW,
            String.join("；",reviews.values()),line.location()));
    }
    return List.copyOf(issues);
  }

  /** Applies the thesis-wide manual-numbering policy to non-heading paragraphs. */
  private static List<Issue> automaticNumberingIssues(MaterialType type,List<BodyLine> body) {
    String prefix=type==MaterialType.TASK_ASSIGNMENT?"HB-TASK-FORMAT-":"HB-PROP-FORMAT-";
    List<Issue> issues=new ArrayList<>();
    Set<String> seen=new HashSet<>();
    int number=0;
    for(BodyLine bodyLine:body) {
      active();
      var line=bodyLine.line();
      if(!seen.add(line.location()) || line.numbering()==null || !line.numbering().automatic()) continue;
      HeadingFormatting heading=headingEvidence(bodyLine);
      int headingLevel=HEADING_RULES.headingLevel(heading);
      boolean headingCandidate=headingLevel>0 || HEADING_RULES.isLowerHeading(line.text())
          || isUnresolvedAutomaticHeading(line);
      if(headingCandidate) continue; // formatIssues emits the heading-compatible rule code.
      number++;
      CheckResult result=headingNumberingResult(line);
      if(result==null) continue;
      String suffix=String.format(Locale.ROOT,"%04d",number);
      if(result.judgement()==Judgement.FAIL) {
        issues.add(new Issue(prefix+"FAIL-"+suffix+"-NUMBERING-01",
            AutomaticNumberingComments.name(result.ruleId()),RuleStatus.FAIL,
            AutomaticNumberingComments.suggestion(result),line.location()));
      } else if(result.judgement()==Judgement.REVIEW) {
        issues.add(new Issue(prefix+"REVIEW-"+suffix+"-NUMBERING-01",
            AutomaticNumberingComments.name(result.ruleId()),RuleStatus.REVIEW,
            AutomaticNumberingComments.reason(result)+"；"+AutomaticNumberingComments.suggestion(result),line.location()));
      }
    }
    return List.copyOf(issues);
  }

  private static String bodyFormatRuleName(String ruleId) {
    return switch(ruleId) {
      case "BODY-FONT" -> "正文字体";
      case "BODY-SIZE" -> "正文字号";
      case "BODY-INDENT" -> "正文首行缩进";
      case "BODY-LINE" -> "正文行距";
      case "CITE-01" -> "正文引用编号格式";
      default -> "正文格式";
    };
  }

  private static boolean isUnresolvedAutomaticHeading(HandbookDocxReader.Line line) {
    if(!line.numbering().automatic() || line.formatting()==null) return false;
    Integer outline=line.formatting().outlineLevel();
    if(outline!=null && outline>=0 && outline<3) return true;
    return isHeadingStyle(line.formatting().paragraphStyleId())
        || isHeadingStyle(line.formatting().paragraphStyleName());
  }

  private static boolean isHeadingStyle(String style) {
    return style!=null && style.replaceAll("\\s+","").matches("(?i)(?:heading|标题)[1-3]");
  }

  private static CheckResult headingNumberingResult(HandbookDocxReader.Line line) {
    var numbering=line.numbering();
    if(!numbering.automatic()) return null;
    boolean confirmed=!numbering.uncertain() && numbering.label()!=null && !numbering.label().isBlank();
    return new CheckResult("NUMBERING-01",Applicability.APPLICABLE,ExecutionStatus.EXECUTED,
        confirmed?Judgement.FAIL:Judgement.REVIEW,"使用手动输入的编号",
        confirmed?("自动序号".equals(numbering.label())?"自动序号":"自动列表编号")
            :"编号设置不完整，无法确认编号类型",
        confirmed?"AUTOMATIC_NUMBERING_FORBIDDEN":"AUTOMATIC_NUMBERING_UNCONFIRMED",line.source());
  }

  private static HeadingFormatting headingEvidence(BodyLine bodyLine) {
    var line=bodyLine.line();
    List<RunModel> runs=mappedRuns(bodyLine,true);
    SourceAddress source=line.source()==null?null:source(line.source(),bodyLine.prefixLength(),
        bodyLine.prefixLength()+bodyLine.text().length());
    BodyParagraphEvidence paragraph=line.formatting()==null
        ?new BodyParagraphEvidence(runs,null,null,null,null,null,null,source,null,null,null,true,true,true,true)
        :new BodyParagraphEvidence(line.formatting(),runs,source);
    var numbering=line.numbering();
    return new HeadingEvidence(paragraph,line.formatting()==null?null:line.formatting().alignment(),
        line.formatting()==null?null:line.formatting().outlineLevel(),
        line.formatting()==null?null:line.formatting().paragraphStyleId(),
        line.formatting()==null?null:line.formatting().paragraphStyleName(),
        numbering.automatic(),numbering.label());
  }

  private static String headingReviewSummary(String ruleId) {
    String property=switch(ruleId) {
      case "HEAD-01-ALIGNMENT" -> "对齐";
      case "HEADING-FONT", "HEAD-05-FONT" -> "字体";
      case "HEADING-SIZE", "HEAD-05-SIZE" -> "字号";
      case "HEADING-LINE", "HEAD-05-LINE" -> "行距";
      case "HEAD-03-INDENT", "HEAD-05-INDENT" -> "缩进";
      case "HEAD-01-SPACING", "HEAD-02-SPACING", "HEAD-03-SPACING" -> "编号后空格";
      default -> "格式";
    };
    return "标题"+property+"证据无法解析，需人工核验";
  }

  private static ReferenceInspection inspectReferences(List<HandbookDocxReader.Line> proposalLines,
      HandbookDocxReader.Line proposalHeading) {
    List<Integer> headings=new ArrayList<>();
    for(int i=0;i<proposalLines.size();i++) if(isReferenceHeading(proposalLines.get(i).text())) headings.add(i);
    if(headings.isEmpty()) {
      ReferenceSection inferred=inferReferenceSection(proposalLines);
      if(inferred!=null) return new ReferenceInspection(auditReferences(inferred,false),inferred.entries());
      return new ReferenceInspection(auditReferences(new ReferenceSection(proposalHeading,List.of()),true),List.of());
    }
    if(headings.size()!=1) {
      String locations=headings.stream().map(i->proposalLines.get(i).location()).distinct()
          .reduce((first,next)->first+"；"+next).orElse("开题报告 / 参考文献");
      return new ReferenceInspection(List.of(new Issue("REF-REVIEW","参考文献范围",RuleStatus.REVIEW,
          "开题报告中存在多个参考文献标题，无法唯一确定文献表范围，需人工核验",locations)),List.of());
    }

    int headingIndex=headings.getFirst();
    var heading=proposalLines.get(headingIndex);
    List<HandbookDocxReader.Line> entries=new ArrayList<>();
    for(int i=headingIndex+1;i<proposalLines.size();i++) {
      active();
      var line=proposalLines.get(i);
      if(isReferenceBoundary(line.text())) break;
      if(!normalize(line.text()).isBlank()) entries.add(line);
    }
    ReferenceSection section=new ReferenceSection(heading,List.copyOf(entries));
    return new ReferenceInspection(auditReferences(section,false),section.entries());
  }

  private static ReferenceSection inferReferenceSection(List<HandbookDocxReader.Line> lines) {
    List<Integer> declarations=new ArrayList<>();
    for(int i=0;i<lines.size();i++) if(isReferenceOutlineDeclaration(lines.get(i).text())) declarations.add(i);
    if(declarations.size()!=1) return null;
    int declarationIndex=declarations.getFirst();
    HandbookDocxReader.Line declaration=lines.get(declarationIndex);
    List<HandbookDocxReader.Line> entries=new ArrayList<>();
    int boundary=declarationIndex+1;
    while(boundary<lines.size()) {
      active();
      var line=lines.get(boundary);
      if(!line.cell().equals(declaration.cell()) || normalize(line.text()).isBlank() || isReferenceBoundary(line.text())) break;
      entries.add(line);
      boundary++;
    }
    if(entries.size()<10 || boundary>=lines.size() || !isStudentSignature(lines.get(boundary).text())) return null;
    List<ReferenceTextEvidence> evidence=entries.stream().map(HandbookInspector::referenceEvidence).toList();
    if(evidence.stream().anyMatch(item->item.source()==null || item.uncertain())) return null;
    ReferenceParseResult parsed=REFERENCE_PARSER.parseEntries(evidence);
    if(!parsed.unparsed().isEmpty() || parsed.entries().size()!=entries.size()) return null;
    return new ReferenceSection(declaration,List.copyOf(entries));
  }

  private static boolean isReferenceOutlineDeclaration(String raw) {
    String value=normalize(raw);
    return value.contains("提纲") && value.contains("最后") && value.contains("附") &&
        value.contains("致谢") && value.contains("参考文献");
  }

  private static boolean isStudentSignature(String raw) {
    return normalize(raw).matches("学生\\(签名\\)[:：]?.*");
  }

  private static ReferenceTextEvidence referenceEvidence(HandbookDocxReader.Line line) {
    var numbering=line.numbering();
    return new ReferenceTextEvidence(line.text(),line.source(),numbering.label(),numbering.separatorSpaces(),
        numbering.formatTrailingSpaces(),numbering.automatic(),
        line.unresolved() || line.drawing() || numbering.uncertain(),numbering.suffix());
  }

  private static boolean isReferenceHeading(String raw) {
    String heading=normalize(raw);
    return heading.matches("(?i)(?:(?:[0-9]+(?:\\.[0-9]+)*[、.．]?|[一二三四五六七八九十]+[、.．]))?参考文献")
        || heading.equalsIgnoreCase("references");
  }

  private static boolean isReferenceBoundary(String raw) {
    String value=normalize(raw);
    return isLabel(raw) || value.contains("(签名)")
        || value.matches("(?:致谢|Acknowledgements?|附录.*|Appendix.*)");
  }

  private static List<Issue> auditReferences(ReferenceSection section,boolean missingHeading) {
    List<HandbookDocxReader.Line> sourceLines=new ArrayList<>();
    sourceLines.add(section.heading());
    sourceLines.addAll(section.entries());
    List<ReferenceTextEvidence> evidence=new ArrayList<>();
    Map<SourceAddress,ParagraphFormatting> formattingBySource=new LinkedHashMap<>();
    for(var line:sourceLines) {
      active();
      if(line.source()!=null) formattingBySource.put(line.source(),paragraphFormatting(line));
      if(line==section.heading() || normalize(line.text()).isBlank()) continue;
      if(line.source()==null) {
        return List.of(new Issue("REF-REVIEW","参考文献源段落",RuleStatus.REVIEW,
            "参考文献段落缺少原始 DOCX 地址，无法运行论文规则或安全定位批注",line.location()));
      }
      evidence.add(referenceEvidence(line));
    }
    ReferenceParseResult parsed=REFERENCE_PARSER.parseEntries(evidence);
    ReferenceAuditResult audit=ReferenceRules.audit(parsed.entries(),parsed.unparsed(),formattingBySource,
        REFERENCE_RULES,section.heading().source());
    Map<String,List<CheckResult>> grouped=new LinkedHashMap<>();
    for(CheckResult finding:audit.findings()) {
      active();
      if(finding.judgement()==Judgement.PASS) continue;
      grouped.computeIfAbsent(finding.ruleId(),ignored->new ArrayList<>()).add(finding);
    }

    List<Issue> issues=new ArrayList<>();
    List<HandbookDocxReader.Line> candidateLines=new ArrayList<>();
    candidateLines.add(section.heading());candidateLines.addAll(section.entries());
    for(var group:grouped.entrySet()) {
      String ruleCode=group.getKey();
      List<CheckResult> findings=group.getValue();
      Map<HandbookDocxReader.Line,List<CheckResult>> failuresByLine=new LinkedHashMap<>();
      List<CheckResult> reviewFindings=new ArrayList<>();
      List<HandbookDocxReader.Line> reviewedLines=new ArrayList<>();
      boolean mappingUnknown=false;
      List<HandbookDocxReader.Line> uncertainNumberLines=new ArrayList<>();
      var countCoverage=audit.coverage().get("REF-05");
      boolean countIncomplete="REF-05".equals(ruleCode) &&
          (!parsed.unparsed().isEmpty() || countCoverage!=null && countCoverage.unknownCount()>0);
      for(CheckResult finding:findings) {
        HandbookDocxReader.Line line=mapSource(finding.source(),candidateLines);
        boolean unknownNumber="REF-07".equals(ruleCode) && line!=null && line.numbering().uncertain();
        boolean unknownApplicability=finding.applicability()!=null &&
            finding.applicability().name().equals("UNKNOWN");
        boolean executionIncomplete=finding.executionStatus()!=null &&
            !finding.executionStatus().name().equals("EXECUTED");
        boolean review=missingHeading && "REF-05".equals(ruleCode) || countIncomplete || line==null ||
            unknownNumber || finding.judgement()==Judgement.REVIEW || unknownApplicability || executionIncomplete;
        if(review) {
          reviewFindings.add(finding);
          if(line==null) mappingUnknown=true;
          else reviewedLines.add(line);
          if(unknownNumber) uncertainNumberLines.add(line);
        } else {
          failuresByLine.computeIfAbsent(line,ignored->new ArrayList<>()).add(finding);
        }
      }

      int failureNumber=0;
      for(var failure:failuresByLine.entrySet()) {
        LinkedHashSet<String> messages=new LinkedHashSet<>();
        for(CheckResult finding:failure.getValue()) {
          String message=ReferenceRuleComments.wordComment(finding);
          if(message!=null && !message.isBlank()) messages.add(message);
        }
        failureNumber++;
        String failureCode=failureNumber==1?ruleCode:ruleCode+"-"+String.format(Locale.ROOT,"%04d",failureNumber);
        issues.add(new Issue(failureCode,ReferenceRuleComments.name(ruleCode),RuleStatus.FAIL,
            messages.isEmpty()?"该参考文献格式不符合论文规则":String.join("\n",messages),failure.getKey().location()));
      }
      if(!reviewFindings.isEmpty()) {
        LinkedHashSet<String> messages=new LinkedHashSet<>();
        if("REF-05".equals(ruleCode) && missingHeading)
          messages.add("未找到明确的参考文献标题，无法确定参考文献范围或篇数，需人工核验");
        else if(countIncomplete)
          messages.add("参考文献总数证据不完整，无法确认是否达到 10 篇");
        else {
          if(mappingUnknown)
            messages.add("共享规则结果无法唯一映射回原始参考文献段落，需人工核验");
          if(!uncertainNumberLines.isEmpty())
            messages.add("参考文献使用了无法解析的 Word 自动编号，编号连续性需人工核验");
          for(CheckResult finding:reviewFindings) {
            HandbookDocxReader.Line line=mapSource(finding.source(),candidateLines);
            if("REF-07".equals(ruleCode) && line!=null && line.numbering().uncertain()) continue;
            String message=ReferenceRuleComments.reason(finding);
            if(message!=null && !message.isBlank()) messages.add(message);
          }
        }
        if(messages.isEmpty()) messages.add("该参考文献规则的证据不完整，需人工核验");
        String reviewCode=failuresByLine.isEmpty()?ruleCode:ruleCode+"-REVIEW";
        issues.add(new Issue(reviewCode,ReferenceRuleComments.name(ruleCode),RuleStatus.REVIEW,
            String.join("\n",messages),locations(reviewedLines,section.heading())));
      }
    }

    List<HandbookDocxReader.Line> uncertainNumberLines=sourceLines.stream()
        .filter(line->line!=section.heading() && line.numbering().uncertain()).toList();
    if(!uncertainNumberLines.isEmpty() && !grouped.containsKey("REF-07")) {
      issues.add(new Issue("REF-07",ReferenceRuleComments.name("REF-07"),RuleStatus.REVIEW,
          "参考文献使用了无法解析的 Word 自动编号，编号连续性需人工核验",
          uncertainNumberLines.stream().map(HandbookDocxReader.Line::location).distinct()
              .reduce((first,next)->first+"；"+next).orElse(section.heading().location())));
    }

    var countCoverage=audit.coverage().get("REF-05");
    if(!parsed.unparsed().isEmpty() && !grouped.containsKey("REF-05")) {
      issues.add(new Issue("REF-05",ReferenceRuleComments.name("REF-05"),RuleStatus.REVIEW,
          "存在无法解析的非空文献条目，文献总数不完整，无法确认是否达到 10 篇",
          candidateLines.stream().filter(line->mapSource(parsed.unparsed().getFirst().source(),List.of(line))!=null)
              .map(HandbookDocxReader.Line::location).findFirst().orElse(section.heading().location())));
    } else if(countCoverage!=null && countCoverage.unknownCount()>0 && !grouped.containsKey("REF-05")) {
      issues.add(new Issue("REF-05",ReferenceRuleComments.name("REF-05"),RuleStatus.REVIEW,
          "文献总数证据不完整，无法确认是否达到 10 篇",section.heading().location()));
    }

    if(!parsed.unparsed().isEmpty()) {
      List<HandbookDocxReader.Line> mapped=parsed.unparsed().stream()
          .map(item->mapSource(item.source(),section.entries())).filter(Objects::nonNull).toList();
      String locations=mapped.stream().map(HandbookDocxReader.Line::location).distinct()
          .reduce((first,next)->first+"；"+next).orElse(section.heading().location());
      String message="参考文献标题下存在无法按论文规则解析的非空条目，数量及著录格式需要人工核验";
      issues.add(new Issue("REF-REVIEW","参考文献条目解析",RuleStatus.REVIEW,message,locations));
    }
    return List.copyOf(issues);
  }

  private static String locations(List<HandbookDocxReader.Line> lines,HandbookDocxReader.Line fallback) {
    return lines.stream().filter(Objects::nonNull).map(HandbookDocxReader.Line::location).distinct()
        .reduce((first,next)->first+"；"+next).orElse(fallback.location());
  }

  private static HandbookDocxReader.Line mapSource(SourceAddress source,List<HandbookDocxReader.Line> lines) {
    if(source==null) return null;
    List<HandbookDocxReader.Line> matches=lines.stream().filter(line->line.source()!=null &&
        line.source().partName().equals(source.partName()) &&
        line.source().elementPath().equals(source.elementPath()) &&
        source.start()>=line.source().start() && source.end()<=line.source().end() &&
        source.start()<=source.end()).toList();
    return matches.size()==1?matches.getFirst():null;
  }

  private static ParagraphFormatting paragraphFormatting(HandbookDocxReader.Line line) {
    List<RunModel> runs=mappedRuns(new BodyLine(line,line.text(),0),false);
    SourceAddress source=source(line.source(),0,line.text().length());
    if(line.formatting()!=null) return new BodyParagraphEvidence(line.formatting(),runs,source);
    return new BodyParagraphEvidence(runs,null,null,null,null,null,null,source,null,null,null,
        true,true,true,true);
  }

  private static List<CheckResult> assess(BodyLine body) {
    HandbookDocxReader.Line line=body.line();
    List<RunModel> paragraphRuns=mappedRuns(body,false);
    ParagraphFormatting paragraph=new BodyParagraphEvidence(line.formatting(),paragraphRuns,
        source(line.source(),0,line.text().length()));
    List<CheckResult> results=new ArrayList<>();
    results.add(FORMAT_CHECKER.checkLineSpacing("BODY-LINE",paragraph));
    results.add(FORMAT_CHECKER.checkIndent(paragraph,BODY_RULES,"BODY-INDENT"));
    List<RunModel> contentRuns=relevantRuns(body);
    for(RunModel run:CITATION_FORMAT_CHECKER.bodyRunsWithoutCitations(contentRuns)) {
      results.add(FORMAT_CHECKER.checkFont(run,BODY_RULES,"BODY-FONT"));
      results.add(FORMAT_CHECKER.checkSize(run,BODY_RULES,"BODY-SIZE"));
    }
    CITATION_FORMAT_CHECKER.check(contentRuns,source(line.source(),body.prefixLength(),
        body.prefixLength()+body.text().length())).ifPresent(results::add);
    return List.copyOf(results);
  }

  private static String reviewSummary(CheckResult result) {
    String property=switch(result.ruleId()) {
      case "BODY-FONT" -> "字体";
      case "BODY-SIZE" -> "字号";
      case "BODY-INDENT" -> "首行缩进";
      case "BODY-LINE" -> "行距";
      case "CITE-01" -> "引用编号字体、字号或上标";
      default -> "格式";
    };
    return "正文"+property+"证据无法解析，需人工核验";
  }

  private static List<RunModel> relevantRuns(BodyLine body) {
    return mappedRuns(body,true);
  }

  private static List<RunModel> mappedRuns(BodyLine body,boolean contentOnly) {
    if(body.line().source()==null) return List.of();
    List<RunModel> result=new ArrayList<>();int offset=0;
    for(var run:body.line().runs()) {
      int start=contentOnly?Math.max(0,body.prefixLength()-offset):0;
      int end=contentOnly?Math.min(run.text().length(),Math.max(0,body.prefixLength()+body.text().length()-offset)):
          run.text().length();
      if(start<end) result.add(new RunModel(run.text().substring(start,end),
          body.line().unresolved()||run.fontUnknown()?null:run.asciiFont(),
          body.line().unresolved()||run.fontUnknown()?null:run.highAnsiFont(),
          body.line().unresolved()||run.fontUnknown()?null:run.eastAsiaFont(),
          body.line().unresolved()||run.fontUnknown()?null:run.complexFont(),
          body.line().unresolved()||run.sizeUnknown()?null:run.sizeHalfPoints(),
          body.line().unresolved()||run.sizeUnknown()?null:run.complexSizeHalfPoints(),null,
          run.verticalAlignment(),source(body.line().source(),offset+start,offset+end)));
      offset+=run.text().length();
    }
    return List.copyOf(result);
  }

  private static SourceAddress source(SourceAddress paragraph,int start,int end) {
    return new SourceAddress(paragraph.partName(),paragraph.elementPath(),
        paragraph.start()+start,paragraph.start()+end);
  }

  private record BodyParagraphEvidence(List<RunModel> runs,Integer firstLineIndentTwips,
      Integer leftIndentTwips,Integer leftIndentChars,Integer rightIndentTwips,Integer lineTwips,
      String lineRule,SourceAddress source,Integer firstLineChars,Integer hangingIndentTwips,
      Integer hangingIndentChars,boolean firstLineEvidenceInvalid,boolean hangingEvidenceInvalid,
      boolean leftEvidenceInvalid,boolean lineSpacingEvidenceInvalid) implements ParagraphFormatting {
    BodyParagraphEvidence(HandbookDocxFormatting.Paragraph evidence,List<RunModel> runs,SourceAddress source) {
      this(runs,evidence.firstLineTwips(),evidence.leftIndentTwips(),evidence.leftIndentChars(),
          evidence.rightIndentTwips(),evidence.lineTwips(),evidence.lineRule(),source,evidence.firstLineChars(),
          evidence.hangingIndentTwips(),evidence.hangingIndentChars(),evidence.firstLineEvidenceInvalid(),
          evidence.hangingEvidenceInvalid(),evidence.leftEvidenceInvalid(),evidence.lineSpacingEvidenceInvalid());
    }
  }

  private record HeadingEvidence(BodyParagraphEvidence paragraph,String alignment,Integer outlineLevel,
      String paragraphStyleId,String paragraphStyleName,boolean automaticNumberingActive,
      String numberingLabel) implements HeadingFormatting {
    @Override public List<RunModel> runs(){return paragraph.runs();}
    @Override public Integer firstLineIndentTwips(){return paragraph.firstLineIndentTwips();}
    @Override public Integer firstLineChars(){return paragraph.firstLineChars();}
    @Override public Integer leftIndentTwips(){return paragraph.leftIndentTwips();}
    @Override public Integer leftIndentChars(){return paragraph.leftIndentChars();}
    @Override public Integer rightIndentTwips(){return paragraph.rightIndentTwips();}
    @Override public Integer hangingIndentTwips(){return paragraph.hangingIndentTwips();}
    @Override public Integer hangingIndentChars(){return paragraph.hangingIndentChars();}
    @Override public Integer lineTwips(){return paragraph.lineTwips();}
    @Override public String lineRule(){return paragraph.lineRule();}
    @Override public SourceAddress source(){return paragraph.source();}
    @Override public boolean firstLineEvidenceInvalid(){return paragraph.firstLineEvidenceInvalid();}
    @Override public boolean hangingEvidenceInvalid(){return paragraph.hangingEvidenceInvalid();}
    @Override public boolean leftEvidenceInvalid(){return paragraph.leftEvidenceInvalid();}
    @Override public boolean lineSpacingEvidenceInvalid(){return paragraph.lineSpacingEvidenceInvalid();}
  }

  private static FieldValue title(List<HandbookDocxReader.Line> lines) {
    List<Integer> found=new ArrayList<>();
    for(int i=0;i<lines.size();i++) {
      if(matchesLabel(lines.get(i).text(),"论文题目")) found.add(i);
    }
    return found.size()==1?value(lines,found.getFirst(),"论文题目",true):new FieldValue("",found.size()>1);
  }
  private static String labelExpression(String label) {
    String names=java.util.regex.Pattern.quote(normalize(label));
    if(label.equals(PROPOSAL[2])) names=java.util.regex.Pattern.quote(
        normalize("预期结果和参考文献"))+"|"+names;
    if(label.equals(PROPOSAL[1])) names+="|"+java.util.regex.Pattern.quote(
        normalize("本课题要研究或解决的问题和拟采用的研究手段（途径）"));
    return LABEL_NUMBER_PREFIX+"(?:"+names+")";
  }
  private static boolean matchesLabel(String text,String label) {
    return normalize(text).matches(labelExpression(label)+"(?:[:：].*)?");
  }
  private static FieldValue value(List<HandbookDocxReader.Line> lines,int start,String label,boolean sameRow) {
    var first=lines.get(start);
    StringBuilder text=new StringBuilder(normalize(first.text().substring(fieldPrefixLength(first.text(),label))));
    boolean unknown=first.drawing() || first.unresolved();
    for(int i=start+1;i<lines.size();i++) {
      active();
      var line=lines.get(i);
      if(!(sameRow?first.row().equals(line.row()):first.cell().equals(line.cell())) ||
          isLabel(line.text()) && !isHeadingFieldCandidate(line,label) &&
              !isDottedNumberSectionLabel(line,label) || isReferenceHeading(line.text())) break;
      if(isHeadingFieldCandidate(line,label) || isDottedNumberSectionLabel(line,label)) {
        if(!isHeadingFieldLabel(line,label))
          text.append(normalize(line.text().substring(fieldPrefixLength(line.text(),label))));
        continue;
      }
      text.append(normalize(line.text()));
      unknown|=line.drawing() || line.unresolved();
    }
    return new FieldValue(text.toString(),unknown);
  }
  private static int formAfter(List<HandbookDocxReader.Block> blocks,int index,String material) {
    for(int i=index+1;i<blocks.size();i++) {
      var block=blocks.get(i);
      if(!block.table() && normalize(block.text()).isBlank()) continue;
      if(!block.table()) return -1;
      boolean field=block.lines().stream().anyMatch(line->matchesLabel(line.text(),"论文题目"));
      boolean section=Arrays.stream(material.equals("任务书")?TASK:PROPOSAL).anyMatch(label->block.lines().stream().anyMatch(line->matchesLabel(line.text(),label)));
      return field || section?i:-1;
    }
    return -1;
  }
  private static boolean isLabel(String text) {
    String value=normalize(text);
    return Arrays.stream(TASK).anyMatch(label->matchesLabel(value,label)) || Arrays.stream(PROPOSAL).anyMatch(label->matchesLabel(value,label)) ||
        value.startsWith("指导教师意见") || value.contains("(签名)") || value.startsWith("论文题目");
  }
  static String normalize(String value) {
    return Normalizer.normalize(value,Normalizer.Form.NFKC).replaceAll("[\\s\\u00a0\\u3000\\u200b\\ufeff]","");
  }
  private static void active() {
    if(Thread.currentThread().isInterrupted()) throw new CancellationException("手册检查已取消");
  }
}
