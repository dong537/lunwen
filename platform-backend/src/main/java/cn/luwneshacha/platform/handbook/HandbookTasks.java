package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** All lifecycle writes acquire a row lock and compare the complete lease token. */
@Service
public class HandbookTasks {
  public record Claim(UUID id,String directory,int attempt,Instant startedAt,long fileSize,String sha256) {
    public String markedPrefix(){return directory+"/marked/attempt-"+attempt+"/";}
    public String markedKey(){return markedPrefix()+"marked.docx";}
  }
  private final HandbookInspectionRepository repository;
  private final TransactionTemplate transaction;
  private final Duration lease;
  public HandbookTasks(HandbookInspectionRepository repository,PlatformTransactionManager manager,HandbookProperties properties) {
    this.repository=repository;transaction=new TransactionTemplate(manager);transaction.setTimeout(60);lease=properties.lease();
  }
  public Optional<Claim> claim(Instant time) {
    Instant now=time.truncatedTo(ChronoUnit.MICROS);
    for(UUID id:repository.candidates(now,now.minus(lease),PageRequest.of(0,10))) {
      Claim claim=transaction.execute(tx->{
        var item=repository.findByIdForUpdate(id).orElse(null);
        if(item==null || !item.canClaim(now,now.minus(lease))) return null;
        item.claim(now);repository.saveAndFlush(item);
        return new Claim(id,item.getStorageDirectory(),item.getAttempts(),now,item.getFileSize(),item.getOriginalSha256());
      });
      if(claim!=null) return Optional.of(claim);
    }
    return Optional.empty();
  }
  public boolean succeed(Claim claim,HandbookResult result,HandbookMarkedArtifact artifact,Instant now) {
    validateResult(result);
    if(artifact==null || artifact.attempt()!=claim.attempt())
      throw new IllegalArgumentException("marked artifact must belong to the claimed attempt");
    return Boolean.TRUE.equals(transaction.execute(tx->{
      var item=repository.findByIdForUpdate(claim.id()).orElse(null);
      if(item==null || !item.owns(claim.attempt(),claim.startedAt(),now,lease)) return false;
      item.succeed(result,artifact,now);repository.saveAndFlush(item);return true;
    }));
  }
  public boolean fail(Claim claim,boolean retryable,String code,String message,Instant now) {
    if(code==null || !code.matches("[A-Z_]{1,64}") || message==null || message.isBlank() || message.length()>500)
      throw new IllegalArgumentException("invalid public inspection error");
    return Boolean.TRUE.equals(transaction.execute(tx->{
      var item=repository.findByIdForUpdate(claim.id()).orElse(null);
      if(item==null || !item.owns(claim.attempt(),claim.startedAt(),now,lease)) return false;
      item.failAttempt(code,message,retryable,now);repository.saveAndFlush(item);return true;
    }));
  }
  public int recoverExpired(Instant now) {
    int count=0;
    for(UUID id:repository.expired(now,now.minus(lease),PageRequest.of(0,20))) {
      boolean changed=Boolean.TRUE.equals(transaction.execute(tx->{
        var item=repository.findByIdForUpdate(id).orElse(null);
        if(item==null) return false;
        if(item.getStatus()==HandbookStatus.PROCESSING && item.getAttempts()>=3 && item.getStartedAt().isBefore(now.minus(lease)))
          item.failAttempt("INSPECTION_TIMEOUT","手册检查超时，请重新上传",false,now);
        else if(item.getStatus()==HandbookStatus.PENDING && !item.isOriginalAvailable() && item.getUploadExpiresAt().isBefore(now))
          item.failUpload("UPLOAD_EXPIRED","手册上传未完成，请重新上传",now);
        else return false;
        repository.saveAndFlush(item);return true;
      }));
      if(changed) count++;
    }
    return count;
  }
  static void validateResult(HandbookResult result) {
    Objects.requireNonNull(result,"inspection result");
    if(!HandbookResult.SCHEMA_VERSION.equals(result.schemaVersion()) ||
        !HandbookResult.CURRENT_RULESET_VERSION.equals(result.rulesetVersion()))
      throw new IllegalArgumentException("unsupported handbook result version");
    var required=EnumSet.of(MaterialType.TASK_ASSIGNMENT,MaterialType.PROPOSAL);
    var found=EnumSet.noneOf(MaterialType.class);
    int failures=0,reviews=0;boolean unavailable=false;
    for(Material material:result.materials()) {
      if(!found.add(material.type())) throw new IllegalArgumentException("duplicate handbook material type");
      int count=(int)material.issues().stream().filter(i->i.status()==RuleStatus.FAIL).count();
      reviews+=(int)material.issues().stream().filter(i->i.status()==RuleStatus.REVIEW).count();
      if(material.recognition()!=Recognition.FOUND || material.coverage()!=Coverage.CHECKED) {
        unavailable=true;
        if(material.problemCount()!=null) throw new IllegalArgumentException("unavailable material has a problem count");
      } else if(!Objects.equals(material.problemCount(),count)) throw new IllegalArgumentException("inconsistent material count");
      failures+=count;
    }
    if(!found.equals(required)) throw new IllegalArgumentException("result must contain one task assignment and one proposal");
    Overall expected=unavailable?Overall.INCOMPLETE:failures>0?Overall.HAS_ISSUES:Overall.NO_ISSUES_IN_CHECKED_SCOPE;
    if(result.problemCount()!=failures || result.reviewCount()!=reviews || result.overall()!=expected)
      throw new IllegalArgumentException("inconsistent handbook summary");
  }
}
