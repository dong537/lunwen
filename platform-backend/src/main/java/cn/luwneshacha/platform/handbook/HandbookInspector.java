package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.*;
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
    return new HandbookResult("1.0","handbook-2026-12-v1",overall,problems,reviews,materials);
  }
  private Material check(MaterialType type,String name,String[] sections,List<HandbookDocxReader.Block> blocks,Map<String,List<Integer>> candidates) {
    List<Integer> positions=candidates.getOrDefault(name,List.of());
    if(positions.size()!=1) return new Material(type,name,positions.isEmpty()?Recognition.NOT_FOUND:Recognition.AMBIGUOUS,
        Coverage.UNAVAILABLE,null,List.of(new Issue("HB-STRUCTURE","材料识别",RuleStatus.REVIEW,
        positions.isEmpty()?"未在正文识别到"+name+"，无法执行该材料检查":"正文中存在多个"+name+"标题，无法确定检查范围",name)));
    var lines=lines(blocks,positions.getFirst(),candidates);
    List<Issue> issues=new ArrayList<>();
    String prefix=type==MaterialType.TASK_ASSIGNMENT?"HB-TASK-":"HB-PROP-";
    FieldValue title=title(lines);
    issues.add(new Issue(prefix+"01","论文题目",title.uncertain()?RuleStatus.REVIEW:title.text().isBlank()?RuleStatus.FAIL:RuleStatus.PASS,
        title.uncertain()?"论文题目字段重复或含无法解析的内容，无法确认唯一题目":title.text().isBlank()?"论文题目不能为空":"已填写",name+" / 论文题目"));
    for(int s=0;s<sections.length;s++) {
      active();
      String section=sections[s];
      List<Integer> found=new ArrayList<>();
      for(int i=0;i<lines.size();i++) if(matchesLabel(lines.get(i).text(),section)) found.add(i);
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
    }
    List<String> signers=type==MaterialType.TASK_ASSIGNMENT?List.of("学生","指导教师","系主任"):List.of("学生","指导教师");
    for(String signer:signers) {
      boolean found=lines.stream().anyMatch(line->normalize(line.text()).matches(".*"+signer+"\\(签名\\).*"));
      issues.add(new Issue(prefix+"SIGN-"+(signer.equals("学生")?"STUDENT":signer.equals("系主任")?"DIRECTOR":"TEACHER"),
          signer+"签名字段",found?RuleStatus.REVIEW:RuleStatus.FAIL,
          found?"已识别签名字段；签名是否已填写、图像是否真实清晰需人工核验":"缺少"+signer+"签名字段",name+" / "+signer+"签名"));
    }
    if(type==MaterialType.PROPOSAL) {
      List<Integer> found=new ArrayList<>();
      for(int i=0;i<lines.size();i++) if(matchesLabel(lines.get(i).text(),"指导教师意见")) found.add(i);
      FieldValue opinion=found.size()==1?value(lines,found.getFirst(),"指导教师意见",false):new FieldValue("",found.size()>1);
      issues.add(new Issue(prefix+"06","指导教师意见",opinion.uncertain()?RuleStatus.REVIEW:opinion.text().isBlank()?RuleStatus.FAIL:RuleStatus.PASS,
          opinion.uncertain()?"指导教师意见重复或含图片及无法解析的对象，无法自动确认":opinion.text().isBlank()?"指导教师意见不能为空":"已填写",name+" / 指导教师意见"));
    }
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
  private static FieldValue title(List<HandbookDocxReader.Line> lines) {
    List<Integer> found=new ArrayList<>();
    for(int i=0;i<lines.size();i++) {
      if(matchesLabel(lines.get(i).text(),"论文题目")) found.add(i);
    }
    return found.size()==1?value(lines,found.getFirst(),"论文题目",true):new FieldValue("",found.size()>1);
  }
  private static String sectionLabel(String text) {return normalize(text).replaceFirst("^[一二三四五六七八九十]+[、.．]","").replaceFirst("[:：]$","");}
  private static boolean matchesLabel(String text,String label) {
    String value=sectionLabel(text);
    return value.equals(label) || value.startsWith(label+":") || value.startsWith(label+"：");
  }
  private static FieldValue value(List<HandbookDocxReader.Line> lines,int start,String label,boolean sameRow) {
    var first=lines.get(start);
    StringBuilder text=new StringBuilder(sectionLabel(first.text()).replaceFirst("^"+label+"[:：]?",""));
    boolean unknown=first.drawing() || first.unresolved();
    for(int i=start+1;i<lines.size();i++) {
      active();
      var line=lines.get(i);
      if(!(sameRow?first.row().equals(line.row()):first.cell().equals(line.cell())) || isLabel(line.text())) break;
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
