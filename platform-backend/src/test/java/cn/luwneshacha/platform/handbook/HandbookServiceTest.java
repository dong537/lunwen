package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.luwneshacha.platform.account.*;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiException;
import cn.luwneshacha.platform.storage.ObjectStorage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.*;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Exercises the real service, entity and document validator; only DB/COS boundaries are isolated. */
class HandbookServiceTest {
  private final HandbookInspectionRepository inspections=mock(HandbookInspectionRepository.class);
  private final UserRepository users=mock(UserRepository.class);
  private final Map<UUID,HandbookInspection> records=new LinkedHashMap<>();
  private final Map<Long,User> accounts=new HashMap<>();
  private final Storage storage=new Storage();
  private final Transactions transactions=new Transactions();
  private final HandbookService service=new HandbookService(inspections,users,storage,new HandbookInspector(),transactions);
  private User student,teacher,otherStudent,otherTeacher,admin;

  @BeforeEach void setup() {
    teacher=user(10,Role.TEACHER,null);
    otherTeacher=user(11,Role.TEACHER,null);
    student=user(20,Role.STUDENT,teacher.getId());
    otherStudent=user(21,Role.STUDENT,otherTeacher.getId());
    admin=user(1,Role.ADMIN,null);
    when(users.findById(anyLong())).thenAnswer(call->Optional.ofNullable(accounts.get(call.getArgument(0))));
    when(users.findByIdForUpdate(anyLong())).thenAnswer(call->Optional.ofNullable(accounts.get(call.getArgument(0))));
    when(inspections.saveAndFlush(any())).thenAnswer(call->{
      HandbookInspection item=call.getArgument(0);records.put(item.getId(),item);return item;
    });
    when(inspections.findById(any())).thenAnswer(call->Optional.ofNullable(records.get(call.getArgument(0))));
    when(inspections.findByIdForUpdate(any())).thenAnswer(call->Optional.ofNullable(records.get(call.getArgument(0))));
  }

  @Test void studentCanReadOwnRecordButCannotReadAnotherStudentsRecord() {
    var own=record(student,true);var foreign=record(otherStudent,true);
    assertEquals(own.getId().toString(),service.detail(actor(student),own.getId()).id());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.detail(actor(student),foreign.getId()));
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.prepareDownload(actor(student),foreign.getId()));
    assertEquals(0,storage.opens);
  }

  @Test void teachersUseCurrentRelationshipOnEveryRead() {
    var item=record(student,true);
    assertEquals(item.getId().toString(),service.detail(actor(teacher),item.getId()).id());
    student.updateProfile(student.getName(),student.getMajor(),otherTeacher.getId());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.detail(actor(teacher),item.getId()));
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.studentHistory(actor(teacher),student.getId(),1,20));
    assertEquals(item.getId().toString(),service.detail(actor(otherTeacher),item.getId()).id());
  }

  @Test void administratorHasNoImplicitHandbookAccess() {
    var item=record(student,true);
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.detail(actor(admin),item.getId()));
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.prepareDownload(actor(admin),item.getId()));
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.studentHistory(actor(admin),student.getId(),1,20));
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.mine(actor(admin),1,20));
  }

  @Test void collegeAdministratorCanReadOnlyCurrentlyAssignedStudentsInOwnCollege() throws Exception {
    var supervisor=user(12,Role.ADMIN,null);
    supervisor.updateProfile(supervisor.getName(),supervisor.getMajor(),null,"SCIENCE");
    student.updateProfile(student.getName(),student.getMajor(),supervisor.getId(),"SCIENCE");
    var item=record(student,true);byte[] original={1,2,3};
    storage.objects.put(item.getStorageDirectory()+"/original.docx",original);
    when(inspections.findByStudentIdOrderByCreatedAtDescIdDesc(eq(student.getId()),any()))
        .thenAnswer(call->new PageImpl<>(List.of(item),call.getArgument(1),1));

    var history=service.studentHistory(actor(supervisor),student.getId(),1,20);
    assertEquals(item.getId().toString(),history.items().getFirst().id());
    assertEquals(item.getId().toString(),service.detail(actor(supervisor),item.getId()).id());
    var response=new HandbookController(service).original(actor(supervisor),item.getId());
    var output=new ByteArrayOutputStream();Objects.requireNonNull(response.getBody()).writeTo(output);
    assertArrayEquals(original,output.toByteArray());assertEquals(1,storage.opens);assertEquals(1,storage.closes);
  }

  @Test void collegeAdministratorCannotReadUnassignedOrCrossCollegeStudentRecords() {
    var supervisor=user(12,Role.ADMIN,null);
    supervisor.updateProfile(supervisor.getName(),supervisor.getMajor(),null,"SCIENCE");
    student.updateProfile(student.getName(),student.getMajor(),teacher.getId(),"SCIENCE");
    otherStudent.updateProfile(otherStudent.getName(),otherStudent.getMajor(),supervisor.getId(),"ARTS");
    for(var pupil:List.of(student,otherStudent)) {
      var item=record(pupil,true);
      assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.detail(actor(supervisor),item.getId()));
      assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.prepareDownload(actor(supervisor),item.getId()));
      assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.studentHistory(actor(supervisor),pupil.getId(),1,20));
    }
    assertEquals(0,storage.opens);
  }

  @Test void collegeAdministratorDownloadRechecksCollegeImmediatelyBeforeStreaming() {
    var supervisor=user(12,Role.ADMIN,null);
    supervisor.updateProfile(supervisor.getName(),supervisor.getMajor(),null,"SCIENCE");
    student.updateProfile(student.getName(),student.getMajor(),supervisor.getId(),"SCIENCE");
    var item=record(student,true);
    var plan=service.prepareDownload(actor(supervisor),item.getId());
    student.updateProfile(student.getName(),student.getMajor(),supervisor.getId(),"ARTS");
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.openDownload(plan));
    assertEquals(0,storage.opens);
  }

  @Test void missingOrInactiveActorAndRequiredPasswordChangeCannotUseExistingPrincipal() {
    var item=record(student,true);var principal=actor(student);
    assertApi(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED",()->service.detail(null,item.getId()));
    student.setActive(false);
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.detail(principal,item.getId()));
    student.setActive(true);student.changePassword("replacement",true);
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.detail(principal,item.getId()));
    accounts.remove(student.getId());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.detail(principal,item.getId()));
  }

  @Test void downloadRechecksPasswordImmediatelyBeforeOpeningStorage() {
    var item=record(student,true);
    var plan=service.prepareDownload(actor(student),item.getId());
    student.changePassword("changed-password-hash",false);
    assertApi(HttpStatus.UNAUTHORIZED,"SESSION_EXPIRED",()->service.openDownload(plan));
    assertEquals(0,storage.opens);
  }

  @Test void controllerDoesNotOpenStorageUntilStreamingAndRechecksChangedTeacher() throws Exception {
    var item=record(student,true);
    var response=new HandbookController(service).original(actor(teacher),item.getId());
    assertEquals(0,storage.opens);
    assertEquals("private, no-store",response.getHeaders().getCacheControl());
    student.updateProfile(student.getName(),student.getMajor(),otherTeacher.getId());
    var body=Objects.requireNonNull(response.getBody());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->body.writeTo(new ByteArrayOutputStream()));
    assertEquals(0,storage.opens);
  }

  @Test void successfulStreamingReturnsOriginalAndClosesObjectStream() throws Exception {
    var item=record(student,true);byte[] original={1,2,3};
    storage.objects.put(item.getStorageDirectory()+"/original.docx",original);
    var response=new HandbookController(service).original(actor(student),item.getId());
    var output=new ByteArrayOutputStream();Objects.requireNonNull(response.getBody()).writeTo(output);
    assertArrayEquals(original,output.toByteArray());
    assertEquals(1,storage.opens);assertEquals(1,storage.closes);
  }

  @Test void originalIsNotDownloadableUntilUploadConfirmedButRemainsAfterInspectionFailure() {
    var item=record(student,false);
    assertFalse(service.detail(actor(student),item.getId()).canDownloadOriginal());
    assertApi(HttpStatus.CONFLICT,"FILE_NOT_AVAILABLE",()->service.prepareDownload(actor(student),item.getId()));
    Instant now=Instant.now();item.confirmUploaded(now);item.claim(now);
    item.failAttempt("INVALID_DOCX","手册无法解析",false,now.plusSeconds(1));
    assertEquals(HandbookStatus.FAILED,service.detail(actor(student),item.getId()).status());
    assertTrue(service.detail(actor(student),item.getId()).canDownloadOriginal());
    assertDoesNotThrow(()->service.prepareDownload(actor(student),item.getId()));
  }

  @Test void historyUsesOneBasedPagesAndRejectsInvalidLimits() {
    var item=record(student,true);
    when(inspections.findByStudentIdOrderByCreatedAtDescIdDesc(eq(student.getId()),any()))
        .thenAnswer(call->{
          org.springframework.data.domain.Pageable page=call.getArgument(1);
          return new PageImpl<>(page.getPageNumber()==1?List.of(item):List.of(),page,21);
        });
    var history=service.mine(actor(student),2,20);
    assertEquals(21,history.total());assertEquals(2,history.page());assertEquals(20,history.size());
    assertEquals(item.getId().toString(),history.items().getFirst().id());
    assertApi(HttpStatus.BAD_REQUEST,"INVALID_PAGE",()->service.mine(actor(student),0,20));
    assertApi(HttpStatus.BAD_REQUEST,"INVALID_PAGE",()->service.mine(actor(student),1,101));
  }

  @Test void uploadValidatesAndStoresActualBytesBeforeReleasingQueue() throws Exception {
    byte[] original=docx();
    var view=service.upload(actor(student),file("C:\\fakepath\\手册.DOCX",original));
    var item=records.get(UUID.fromString(view.id()));
    assertEquals("手册.DOCX",view.originalFilename());assertEquals(HandbookStatus.PENDING,view.status());
    assertTrue(view.canDownloadOriginal());assertNull(view.result());
    assertEquals(original.length,view.fileSize());
    assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original)),view.sha256());
    assertArrayEquals(original,storage.objects.get(item.getStorageDirectory()+"/original.docx"));
    assertTrue(item.canClaim(Instant.now(),Instant.now().minusSeconds(900)));
  }

  @Test void uploadRejectsStudentDeactivatedBeforeReservationWithoutWritingHistoryOrStorage() throws Exception {
    User disabled=new User(student.getUsername(),"hash",Role.STUDENT,"学生",null,null,false);
    ReflectionTestUtils.setField(disabled,"id",student.getId());disabled.setActive(false);
    when(users.findByIdForUpdate(student.getId())).thenReturn(Optional.of(disabled));

    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.upload(actor(student),file("手册.docx",docx())));
    assertTrue(records.isEmpty());assertTrue(storage.objects.isEmpty());
  }

  @Test void uploadRejectsStudentDeletedBeforeReservationWithoutWritingHistoryOrStorage() throws Exception {
    when(users.findByIdForUpdate(student.getId())).thenReturn(Optional.empty());

    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.upload(actor(student),file("手册.docx",docx())));
    assertTrue(records.isEmpty());assertTrue(storage.objects.isEmpty());
  }

  @Test void uploadRejectsRequiredPasswordChangeAtReservationWithoutWritingHistoryOrStorage() throws Exception {
    User changed=new User(student.getUsername(),"hash",Role.STUDENT,"学生",null,null,true);
    ReflectionTestUtils.setField(changed,"id",student.getId());
    when(users.findByIdForUpdate(student.getId())).thenReturn(Optional.of(changed));

    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.upload(actor(student),file("手册.docx",docx())));
    assertTrue(records.isEmpty());assertTrue(storage.objects.isEmpty());
  }

  @Test void uploadRejectsChangedRoleAtReservationWithoutWritingHistoryOrStorage() throws Exception {
    User changed=new User(student.getUsername(),"hash",Role.TEACHER,"教师",null,null,false);
    ReflectionTestUtils.setField(changed,"id",student.getId());
    when(users.findByIdForUpdate(student.getId())).thenReturn(Optional.of(changed));

    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.upload(actor(student),file("手册.docx",docx())));
    assertTrue(records.isEmpty());assertTrue(storage.objects.isEmpty());
  }

  @Test void invalidTypeEmptyAndCorruptedDocxNeverReachStorageOrDatabase() {
    assertApi(HttpStatus.BAD_REQUEST,"INVALID_FILE_TYPE",()->service.upload(actor(student),file("手册.pdf",new byte[]{1})));
    assertApi(HttpStatus.BAD_REQUEST,"EMPTY_FILE",()->service.upload(actor(student),file("手册.docx",new byte[0])));
    assertApi(HttpStatus.BAD_REQUEST,"INVALID_DOCX",()->service.upload(actor(student),file("手册.docx",new byte[]{1,2,3})));
    assertTrue(records.isEmpty());assertTrue(storage.objects.isEmpty());
  }

  @Test void declaredOversizeIsRejectedWithoutOpeningInput() {
    var oversized=new MockMultipartFile("file","手册.docx",HandbookFiles.DOCX,new byte[]{1}) {
      @Override public long getSize(){return HandbookFiles.MAX_BYTES+1;}
      @Override public InputStream getInputStream(){fail("超限文件不应打开输入流");return InputStream.nullInputStream();}
    };
    assertApi(HttpStatus.PAYLOAD_TOO_LARGE,"FILE_TOO_LARGE",()->service.upload(actor(student),oversized));
    assertTrue(records.isEmpty());assertTrue(storage.objects.isEmpty());
  }

  @Test void actualStreamSizeLimitCannotBeBypassedByDeclaredSize() {
    var oversized=new MockMultipartFile("file","手册.docx",HandbookFiles.DOCX,new byte[]{1}) {
      @Override public InputStream getInputStream(){
        return new InputStream() {
          long remaining=HandbookFiles.MAX_BYTES+1;
          @Override public int read(){return remaining-->0?0:-1;}
          @Override public int read(byte[] target,int offset,int length) {
            if(remaining==0)return -1;
            int count=(int)Math.min(length,remaining);Arrays.fill(target,offset,offset+count,(byte)0);remaining-=count;return count;
          }
        };
      }
    };
    assertApi(HttpStatus.PAYLOAD_TOO_LARGE,"FILE_TOO_LARGE",()->service.upload(actor(student),oversized));
    assertTrue(records.isEmpty());assertTrue(storage.objects.isEmpty());
  }

  @Test void storageFailureMarksReservationFailedAndCleansOnlyUnpublishedPrefix() throws Exception {
    storage.failPut=true;
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"STORAGE_UNAVAILABLE",()->service.upload(actor(student),file("手册.docx",docx())));
    var item=records.values().iterator().next();
    assertEquals(HandbookStatus.FAILED,item.getStatus());assertFalse(item.isOriginalAvailable());
    assertEquals(List.of(item.getStorageDirectory()+"/"),storage.deleted);
    assertTrue(storage.objects.isEmpty());
  }

  @Test void uncertainPublicationCommitRetainsSourceInsteadOfBlindDeletion() throws Exception {
    transactions.failCommit=2;
    assertThrows(TransactionSystemException.class,()->service.upload(actor(student),file("手册.docx",docx())));
    var item=records.values().iterator().next();
    assertTrue(storage.objects.containsKey(item.getStorageDirectory()+"/original.docx"));
    assertTrue(storage.deleted.isEmpty());
  }

  @Test void uncertainCompensationCommitCannotAuthorizeSourceDeletion() throws Exception {
    storage.failPut=true;transactions.failCommit=2;
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"STORAGE_UNAVAILABLE",()->service.upload(actor(student),file("手册.docx",docx())));
    assertTrue(storage.deleted.isEmpty());
  }

  @Test void storageReadFailureIsRecoverableAndDoesNotChangeInspection() {
    var item=record(student,true);storage.failGet=true;
    var plan=service.prepareDownload(actor(student),item.getId());
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"STORAGE_UNAVAILABLE",()->service.openDownload(plan));
    assertEquals(HandbookStatus.PENDING,item.getStatus());assertTrue(item.isOriginalAvailable());
  }

  private User user(long id,Role role,Long teacherId) {
    var user=new User("user"+id,"initial-password-hash",role,"用户"+id,"计算机",teacherId,false);
    ReflectionTestUtils.setField(user,"id",id);accounts.put(id,user);return user;
  }
  private HandbookInspection record(User student,boolean available) {
    var item=new HandbookInspection(UUID.randomUUID(),student.getId(),"手册.docx",1,"a".repeat(64),Instant.now());
    if(available)item.confirmUploaded(Instant.now());records.put(item.getId(),item);return item;
  }
  private static CurrentUser actor(User user){return CurrentUser.from(user);}
  private static MockMultipartFile file(String name,byte[] bytes){return new MockMultipartFile("file",name,HandbookFiles.DOCX,bytes);}
  private static void assertApi(HttpStatus status,String code,org.junit.jupiter.api.function.Executable action) {
    var error=assertThrows(ApiException.class,action);assertEquals(status,error.status());assertEquals(code,error.code());
  }
  private static byte[] docx() throws IOException {
    var output=new ByteArrayOutputStream();
    try(var zip=new ZipOutputStream(output)) {
      entry(zip,"[Content_Types].xml","<Types xmlns='http://schemas.openxmlformats.org/package/2006/content-types'><Override PartName='/word/document.xml' ContentType='application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml'/></Types>");
      entry(zip,"_rels/.rels","<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'><Relationship Id='rId1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument' Target='word/document.xml'/></Relationships>");
      entry(zip,"word/document.xml","<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body><w:p><w:r><w:t>合订手册</w:t></w:r></w:p></w:body></w:document>");
    }
    return output.toByteArray();
  }
  private static void entry(ZipOutputStream zip,String name,String xml) throws IOException {
    zip.putNextEntry(new ZipEntry(name));zip.write(xml.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
  }
  private static final class Transactions implements PlatformTransactionManager {
    int commits,failCommit;
    @Override public TransactionStatus getTransaction(TransactionDefinition definition){return new SimpleTransactionStatus();}
    @Override public void commit(TransactionStatus status){if(++commits==failCommit)throw new TransactionSystemException("unknown commit receipt");}
    @Override public void rollback(TransactionStatus status){}
  }
  private static final class Storage implements ObjectStorage {
    final Map<String,byte[]> objects=new HashMap<>();final List<String> deleted=new ArrayList<>();
    boolean failPut,failGet;int opens,closes;
    @Override public void put(String key,InputStream content,long size,String type) throws IOException {
      objects.put(key,content.readAllBytes());if(failPut)throw new IOException("simulated partial COS failure");
    }
    @Override public StoredObject get(String key) throws IOException {
      opens++;if(failGet)throw new IOException("simulated COS read failure");
      byte[] data=Objects.requireNonNull(objects.get(key));
      return new StoredObject(new ByteArrayInputStream(data){@Override public void close()throws IOException{super.close();closes++;}},data.length);
    }
    @Override public Optional<StoredMetadata> head(String key) {return Optional.empty();}
    @Override public void deletePrefix(String prefix){deleted.add(prefix);objects.keySet().removeIf(key->key.startsWith(prefix));}
  }
}
