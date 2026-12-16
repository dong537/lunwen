package cn.luwneshacha.platform.handbook;

import cn.luwneshacha.platform.account.*;
import cn.luwneshacha.platform.auth.*;
import cn.luwneshacha.platform.common.*;
import cn.luwneshacha.platform.storage.ObjectStorage;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class HandbookService {
  private static final Logger log=LoggerFactory.getLogger(HandbookService.class);
  private final HandbookInspectionRepository inspections;
  private final UserRepository users;
  private final ObjectStorage storage;
  private final HandbookInspector inspector;
  private final HandbookMarkedDocument markedDocument;
  private final Semaphore markedGenerationSlots=new Semaphore(1);
  private final TransactionTemplate transaction;
  public HandbookService(HandbookInspectionRepository inspections,UserRepository users,ObjectStorage storage,
      HandbookInspector inspector,HandbookMarkedDocument markedDocument,PlatformTransactionManager manager) {
    this.inspections=inspections;this.users=users;this.storage=storage;this.inspector=inspector;
    this.markedDocument=markedDocument;
    transaction=new TransactionTemplate(manager);
  }
  public static final class DownloadPlan {
    private final UUID id;
    private final CurrentUser current;
    private final String filename;
    private final String passwordFingerprint;
    private DownloadPlan(UUID id,CurrentUser current,String filename,String fingerprint) {
      this.id=id;this.current=current;this.filename=filename;passwordFingerprint=fingerprint;
    }
    public String filename(){return filename;}
  }
  public HandbookInspectionView upload(CurrentUser current,MultipartFile file) {
    requireRole(actor(current),Role.STUDENT);
    if(file==null || file.isEmpty()) throw bad("EMPTY_FILE","请选择非空的 DOCX 手册");
    if(file.getSize()>HandbookFiles.MAX_BYTES) throw tooLarge();
    String filename=filename(file.getOriginalFilename());
    if(!filename.toLowerCase(Locale.ROOT).endsWith(".docx")) throw bad("INVALID_FILE_TYPE","手册仅支持 DOCX 文件");
    Path local=null;
    try {
      local=Files.createTempFile("handbook-upload-",".docx");
      HandbookFiles.Evidence evidence;
      try(var input=file.getInputStream()){evidence=HandbookFiles.save(input,local,Duration.ofMinutes(2));}
      if(evidence.size()==0) throw bad("EMPTY_FILE","请选择非空的 DOCX 手册");
      inspector.validate(local);
      UUID id=UUID.randomUUID();Instant now=Instant.now();
      var pending=transaction.execute(tx->{
        User student=actor(current,true);requireRole(student,Role.STUDENT);
        return inspections.saveAndFlush(new HandbookInspection(id,student.getId(),filename,evidence.size(),evidence.sha256(),now));
      });
      try(var input=Files.newInputStream(local)) {
        storage.put(pending.getStorageDirectory()+"/original.docx",input,evidence.size(),HandbookFiles.DOCX);
      } catch(IOException|RuntimeException error) {
        log.warn("handbook_upload_failed inspection={} student={}",id,pending.getStudentId(),error);
        compensateFailedUpload(id,pending.getStorageDirectory());
        throw unavailable("STORAGE_UNAVAILABLE","手册保存失败，请稍后重新上传");
      }
      // An uncertain transaction receipt never authorizes deletion of this source.
      HandbookInspectionView result=transaction.execute(tx->{
        var item=inspections.findByIdForUpdate(id).orElseThrow();
        item.confirmUploaded(Instant.now());inspections.saveAndFlush(item);return HandbookInspectionView.from(item);
      });
      if(result.status()==HandbookStatus.FAILED) throw new ApiException(HttpStatus.CONFLICT,"UPLOAD_EXPIRED","上传用时过长，原稿已保留，请重新上传");
      return result;
    } catch(HandbookFiles.TooLarge error){throw tooLarge();}
    catch(HandbookDocumentException error){throw bad("INVALID_DOCX","文件不是可读取的安全 DOCX 手册，请检查后重新上传");}
    catch(CancellationException error){throw unavailable("VALIDATION_TIMEOUT","手册校验超时，请稍后重新上传");}
    catch(IOException error){
      log.warn("handbook_local_upload_failed",error);
      throw unavailable("UPLOAD_UNAVAILABLE","手册暂时无法保存，请稍后重试");
    } finally {
      if(local!=null) try{Files.deleteIfExists(local);}catch(IOException error){log.error("handbook_upload_local_cleanup_failed",error);}
    }
  }
  public PageResponse<HandbookInspectionView> mine(CurrentUser current,int page,int size) {
    User user=actor(current);requireRole(user,Role.STUDENT);return page(user.getId(),page,size);
  }
  public PageResponse<HandbookInspectionView> studentHistory(CurrentUser current,long studentId,int page,int size) {
    User teacher=actor(current);
    if(!SupervisionScope.isSupervisor(teacher)) throw forbidden();
    assigned(teacher,studentId);
    return page(studentId,page,size);
  }
  public HandbookInspectionView detail(CurrentUser current,UUID id){return HandbookInspectionView.from(authorized(actor(current),id));}
  public DownloadPlan prepareDownload(CurrentUser current,UUID id) {
    User user=actor(current);var item=authorized(user,id);downloadable(item);
    return new DownloadPlan(id,current,item.getOriginalFilename(),PasswordHasher.fingerprint(user.getPasswordHash()));
  }
  public ObjectStorage.StoredObject openDownload(DownloadPlan plan) {
    User user=actor(plan.current);
    if(!PasswordHasher.fingerprint(user.getPasswordHash()).equals(plan.passwordFingerprint))
      throw new ApiException(HttpStatus.UNAUTHORIZED,"SESSION_EXPIRED","登录已失效，请重新登录");
    var item=authorized(user,plan.id);downloadable(item);
    try{return storage.get(item.getStorageDirectory()+"/original.docx");}
    catch(IOException error){log.warn("handbook_download_failed inspection={}",plan.id,error);throw unavailable("STORAGE_UNAVAILABLE","原稿暂时无法下载，请稍后重试");}
  }
  public DownloadPlan prepareMarkedDownload(CurrentUser current,UUID id) {
    User user=actor(current);var item=authorized(user,id);markedDownloadable(item);
    String filename=item.getOriginalFilename();
    filename=filename.substring(0,filename.length()-5)+"_批注后.docx";
    return new DownloadPlan(id,current,filename,PasswordHasher.fingerprint(user.getPasswordHash()));
  }
  public ObjectStorage.StoredObject openMarkedDownload(DownloadPlan plan) {
    User user=actor(plan.current);
    checkPassword(user,plan);
    HandbookInspection item=authorized(user,plan.id);markedDownloadable(item);
    if(!markedGenerationSlots.tryAcquire())
      throw unavailable("MARKED_GENERATION_BUSY","当前批注后手册生成请求较多，请稍后重试");
    Path directory=null;boolean transferred=false;
    try {
      directory=Files.createTempDirectory("handbook-marked-");
      Path original=directory.resolve("original.docx"),marked=directory.resolve("marked.docx");
      HandbookMarkedArtifact artifact=item.getMarkedArtifact();
      if(artifact!=null) {
        String key=item.getStorageDirectory()+"/marked/attempt-"+artifact.attempt()+"/marked.docx";
        ObjectStorage.StoredObject stored;
        try {stored=storage.get(key);}
        catch(IOException error) {
          log.warn("handbook_marked_artifact_read_failed inspection={}",plan.id,error);
          throw unavailable("STORAGE_UNAVAILABLE","批注后的手册暂时无法读取，请稍后重试");
        }
        HandbookFiles.Evidence evidence;
        try(stored) {
          evidence=HandbookFiles.save(stored.stream(),marked,Duration.ofMinutes(5));
        } catch(HandbookFiles.TooLarge error) {
          throw unavailable("MARKED_INTEGRITY_FAILED","保存的批注手册大小校验失败，请联系管理员");
        } catch(CancellationException error) {
          log.warn("handbook_marked_artifact_copy_interrupted inspection={}",plan.id,error);
          throw unavailable("MARKED_GENERATION_TIMEOUT","批注后的手册读取超时，请稍后重试");
        } catch(IOException error) {
          log.warn("handbook_marked_artifact_copy_failed inspection={}",plan.id,error);
          throw unavailable("STORAGE_UNAVAILABLE","批注后的手册暂时无法读取，请稍后重试");
        }
        if(stored.size()!=artifact.size() || evidence.size()!=artifact.size() ||
            !matchesSha256(evidence.sha256(),artifact.sha256()))
          throw unavailable("MARKED_INTEGRITY_FAILED","保存的批注手册完整性校验失败，请稍后重试");
      } else {
        // SUCCESS records created before the artifact manifest migration keep a bounded legacy path.
        ObjectStorage.StoredObject source;
        try {source=storage.get(item.getStorageDirectory()+"/original.docx");}
        catch(IOException error) {
          log.warn("handbook_marked_source_read_failed inspection={}",plan.id,error);
          throw unavailable("STORAGE_UNAVAILABLE","原稿暂时无法读取，请稍后重试");
        }
        HandbookFiles.Evidence evidence;
        try(source) {
          evidence=HandbookFiles.save(source.stream(),original,Duration.ofMinutes(2));
          if(source.size()!=item.getFileSize() || evidence.size()!=item.getFileSize() ||
              !matchesSha256(evidence.sha256(),item.getOriginalSha256()))
            throw unavailable("ORIGINAL_INTEGRITY_FAILED","原稿校验失败，无法生成批注后的手册");
        } catch(HandbookFiles.TooLarge error) {
          throw unavailable("ORIGINAL_INTEGRITY_FAILED","原稿校验失败，无法生成批注后的手册");
        } catch(CancellationException error) {
          log.warn("handbook_marked_source_copy_interrupted inspection={}",plan.id,error);
          throw unavailable("MARKED_GENERATION_TIMEOUT","批注后的手册生成超时，请稍后重试");
        } catch(IOException error) {
          log.warn("handbook_marked_source_copy_failed inspection={}",plan.id,error);
          throw unavailable("STORAGE_UNAVAILABLE","原稿暂时无法读取，请稍后重试");
        }
        try {markedDocument.generate(original,marked,item.getResult());}
        catch(CancellationException error) {
          log.warn("handbook_marked_generation_timeout inspection={}",plan.id,error);
          throw unavailable("MARKED_GENERATION_TIMEOUT","批注后的手册生成超时，请稍后重试");
        } catch(IOException|HandbookDocumentException error) {
          log.warn("handbook_marked_generation_failed inspection={}",plan.id,error);
          throw unavailable("MARKED_DOWNLOAD_FAILED","批注后的手册暂时无法生成，请稍后重试");
        }
      }
      user=actor(plan.current);checkPassword(user,plan);
      item=authorized(user,plan.id);markedDownloadable(item);
      long size=Files.size(marked);
      if(size>HandbookFiles.MAX_BYTES) throw unavailable("MARKED_DOWNLOAD_FAILED","批注后的手册超过下载大小限制");
      InputStream stream=Files.newInputStream(marked);
      Path ownedDirectory=directory;
      AtomicBoolean released=new AtomicBoolean();
      InputStream cleanupStream=new FilterInputStream(stream) {
        @Override public void close() throws IOException {
          if(!released.compareAndSet(false,true)) return;
          IOException failure=null;
          try {super.close();} catch(IOException error) {failure=error;}
          try {
            deleteMarkedDirectory(ownedDirectory);
          } catch(RuntimeException error) {
            if(failure!=null) error.addSuppressed(failure);
            throw error;
          } finally {
            markedGenerationSlots.release();
          }
          if(failure!=null) throw failure;
        }
      };
      transferred=true;
      return new ObjectStorage.StoredObject(cleanupStream,size);
    } catch(ApiException error) {
      throw error;
    } catch(IOException error) {
      log.warn("handbook_marked_local_failure inspection={}",plan.id,error);
      throw unavailable("MARKED_DOWNLOAD_FAILED","批注后的手册暂时无法生成，请稍后重试");
    } finally {
      if(directory!=null && !transferred) deleteMarkedDirectory(directory);
      if(!transferred) markedGenerationSlots.release();
    }
  }
  private static void checkPassword(User user,DownloadPlan plan) {
    if(!PasswordHasher.fingerprint(user.getPasswordHash()).equals(plan.passwordFingerprint))
      throw new ApiException(HttpStatus.UNAUTHORIZED,"SESSION_EXPIRED","登录已失效，请重新登录");
  }
  private static boolean matchesSha256(String actual,String expected) {
    try {
      return MessageDigest.isEqual(HexFormat.of().parseHex(actual),HexFormat.of().parseHex(expected));
    } catch(IllegalArgumentException error) {
      return false;
    }
  }
  private static void markedDownloadable(HandbookInspection item) {
    if(!item.isOriginalAvailable() || item.getStatus()!=HandbookStatus.SUCCESS || item.getResult()==null)
      throw new ApiException(HttpStatus.CONFLICT,"FILE_NOT_AVAILABLE","检查结果尚未完成，批注后的手册暂不可下载");
  }
  private static void deleteMarkedDirectory(Path directory) {
    try {
      try(var files=Files.list(directory)) {for(Path file:files.toList()) Files.deleteIfExists(file);}
      Files.deleteIfExists(directory);
    } catch(IOException error) {log.error("handbook_marked_temp_cleanup_failed",error);}
  }
  private PageResponse<HandbookInspectionView> page(long studentId,int page,int size) {
    if(page<1 || size<1 || size>100) throw bad("INVALID_PAGE","页码须大于0，每页数量为1至100");
    var result=inspections.findByStudentIdOrderByCreatedAtDescIdDesc(studentId,PageRequest.of(page-1,size));
    return new PageResponse<>(result.getContent().stream().map(HandbookInspectionView::from).toList(),result.getTotalElements(),page,size);
  }
  private HandbookInspection authorized(User user,UUID id) {
    if(user.getRole()!=Role.STUDENT && !SupervisionScope.isSupervisor(user)) throw forbidden();
    var item=inspections.findById(id).orElseThrow(()->new ApiException(HttpStatus.NOT_FOUND,"HANDBOOK_NOT_FOUND","手册检查记录不存在"));
    if(user.getRole()==Role.STUDENT && item.getStudentId().equals(user.getId())) return item;
    if(SupervisionScope.isSupervisor(user)){assigned(user,item.getStudentId());return item;}
    throw forbidden();
  }
  private void assigned(User teacher,long studentId) {
    User student=users.findById(studentId).orElseThrow(HandbookService::forbidden);
    if(!SupervisionScope.ownsStudent(teacher,student)) throw forbidden();
  }
  private User actor(CurrentUser current) {
    return actor(current,false);
  }
  private User actor(CurrentUser current,boolean lock) {
    if(current==null) throw new ApiException(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","请先登录");
    User user=(lock?users.findByIdForUpdate(current.id()):users.findById(current.id())).orElseThrow(HandbookService::forbidden);
    if(!user.isActive() || user.isMustChangePassword()) throw forbidden();return user;
  }
  private void compensateFailedUpload(UUID id,String directory) {
    try {
      boolean unpublished=Boolean.TRUE.equals(transaction.execute(tx->{
        var item=inspections.findByIdForUpdate(id).orElse(null);
        if(item==null || item.isOriginalAvailable() || item.getAttempts()!=0) return false;
        item.failUpload("STORAGE_UNAVAILABLE","手册保存失败，请重新上传",Instant.now());inspections.saveAndFlush(item);return true;
      }));
      if(unpublished) storage.deletePrefix(directory+"/");
    } catch(IOException|RuntimeException error){log.error("handbook_upload_compensation_pending inspection={}",id,error);}
  }
  private static void downloadable(HandbookInspection item) {
    if(!item.isOriginalAvailable()) throw new ApiException(HttpStatus.CONFLICT,"FILE_NOT_AVAILABLE","原稿尚未保存完成");
  }
  private static String filename(String value) {
    if(value==null) throw bad("INVALID_FILENAME","文件名不能为空");
    String name=value.replace('\\','/');name=name.substring(name.lastIndexOf('/')+1).replaceAll("[\\p{Cntrl}]","").strip();
    if(name.isEmpty() || name.length()>255) throw bad("INVALID_FILENAME","文件名长度须为1至255字符");return name;
  }
  private static void requireRole(User user,Role role){if(user.getRole()!=role) throw forbidden();}
  private static ApiException bad(String code,String message){return new ApiException(HttpStatus.BAD_REQUEST,code,message);}
  private static ApiException unavailable(String code,String message){return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,code,message);}
  private static ApiException tooLarge(){return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE,"FILE_TOO_LARGE","手册文件不能超过50MiB");}
  private static ApiException forbidden(){return new ApiException(HttpStatus.FORBIDDEN,"FORBIDDEN","无权访问该手册记录");}
}
