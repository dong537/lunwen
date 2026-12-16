package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.luwneshacha.platform.account.*;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiException;
import cn.luwneshacha.platform.storage.ObjectStorage;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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
  private final HandbookService service=new HandbookService(inspections,users,storage,new HandbookInspector(),new HandbookMarkedDocument(),transactions);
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

  @Test void markedDownloadIsAvailableOnlyForCompletedResultsWithAnOriginal() throws Exception {
    var pending=record(student,true);
    assertFalse(service.detail(actor(student),pending.getId()).canDownloadMarked());
    assertApi(HttpStatus.CONFLICT,"FILE_NOT_AVAILABLE",()->service.prepareMarkedDownload(actor(student),pending.getId()));
    pending.claim(Instant.now());
    assertFalse(service.detail(actor(student),pending.getId()).canDownloadMarked());
    pending.failAttempt("INVALID_DOCX","Cannot inspect",false,Instant.now());
    assertFalse(service.detail(actor(student),pending.getId()).canDownloadMarked());
    assertApi(HttpStatus.CONFLICT,"FILE_NOT_AVAILABLE",()->service.prepareMarkedDownload(actor(student),pending.getId()));
    var success=completedRecord(student,docx());
    assertTrue(service.detail(actor(student),success.getId()).canDownloadMarked());
    ReflectionTestUtils.setField(success,"result",null);
    assertFalse(service.detail(actor(student),success.getId()).canDownloadMarked());
    assertApi(HttpStatus.CONFLICT,"FILE_NOT_AVAILABLE",()->service.prepareMarkedDownload(actor(student),success.getId()));
  }

  @Test void markedControllerDownloadsThePersistedMarkedArtifactWithPrivateAttachmentHeaders() throws Exception {
    byte[] original=docx();var item=completedRecord(student,original);
    Set<Path> tempBefore=markedTempDirectories();
    var response=new HandbookController(service).marked(actor(student),item.getId());
    assertEquals(0,storage.opens);
    assertEquals(0,storage.closes);
    assertEquals("private, no-store",response.getHeaders().getCacheControl());
    assertEquals(HandbookFiles.DOCX,response.getHeaders().getContentType().toString());
    assertEquals("handbook_批注后.docx",ContentDisposition.parse(
        response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).getFilename());
    var output=new ByteArrayOutputStream();Objects.requireNonNull(response.getBody()).writeTo(output);
    byte[] savedMarked=storage.objects.get(markedKey(item));
    assertNotNull(savedMarked);
    assertArrayEquals(savedMarked,output.toByteArray());
    assertFalse(Arrays.equals(original,output.toByteArray()));
    assertTrue(zipEntries(output.toByteArray()).containsKey("word/comments.xml"));
    assertTrue(new String(zipEntries(output.toByteArray()).get("word/comments.xml"),StandardCharsets.UTF_8)
        .contains("缺少任务书题目"));
    assertEquals(1,storage.opens);assertEquals(1,storage.closes);
    assertEquals(tempBefore,markedTempDirectories());
    assertArrayEquals(original,storage.objects.get(item.getStorageDirectory()+"/original.docx"));
    assertEquals(HandbookStatus.SUCCESS,item.getStatus());
  }

  @Test void markedControllerFailsWhenResponseBodyRunsOnStorageReadFailure() throws Exception {
    var item=completedRecord(student,docx());storage.failGet=true;
    Set<Path> tempBefore=markedTempDirectories();
    var response=new HandbookController(service).marked(actor(student),item.getId());
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"STORAGE_UNAVAILABLE",
        ()->Objects.requireNonNull(response.getBody()).writeTo(new ByteArrayOutputStream()));
    assertNotNull(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
    assertEquals(1,storage.opens);assertEquals(0,storage.closes);
    assertEquals(tempBefore,markedTempDirectories());
  }

  @Test void markedControllerRechecksTeacherScopeWhenStreamingStarts() throws Exception {
    var item=completedRecord(student,docx());Set<Path> tempBefore=markedTempDirectories();
    var response=new HandbookController(service).marked(actor(teacher),item.getId());
    student.updateProfile(student.getName(),student.getMajor(),otherTeacher.getId());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",
        ()->Objects.requireNonNull(response.getBody()).writeTo(new ByteArrayOutputStream()));
    assertNotNull(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
    assertEquals(0,storage.opens);
    assertEquals(tempBefore,markedTempDirectories());
  }

  @Test void markedControllerDoesNotHoldGenerationResourcesIfAsyncBodyNeverRuns() throws Exception {
    var item=completedRecord(student,docx());Set<Path> tempBefore=markedTempDirectories();
    var response=new HandbookController(service).marked(actor(student),item.getId());
    assertNotNull(response.getBody());
    assertEquals(0,storage.opens);
    assertEquals(tempBefore,markedTempDirectories());

    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    ObjectStorage.StoredObject first=service.openMarkedDownload(plan);
    try {
      assertApi(HttpStatus.SERVICE_UNAVAILABLE,"MARKED_GENERATION_BUSY",()->service.openMarkedDownload(plan));
    } finally {
      first.stream().close();
    }
    try(ObjectStorage.StoredObject retried=service.openMarkedDownload(plan)) {
      assertNotNull(retried.stream());
    }
    assertEquals(tempBefore,markedTempDirectories());
  }

  @Test void markedControllerClosesSourceAndCleansTempFilesWhenResponseWriteFails() throws Exception {
    var item=completedRecord(student,docx());Set<Path> tempBefore=markedTempDirectories();
    var response=new HandbookController(service).marked(actor(student),item.getId());
    OutputStream interrupted=new OutputStream() {
      @Override public void write(int value) throws IOException {throw new IOException("client disconnected");}
      @Override public void write(byte[] bytes,int offset,int length) throws IOException {throw new IOException("client disconnected");}
    };
    assertThrows(IOException.class,()->Objects.requireNonNull(response.getBody()).writeTo(interrupted));
    assertEquals(1,storage.opens);assertEquals(1,storage.closes);
    assertEquals(tempBefore,markedTempDirectories());
  }

  @Test void markedDownloadRejectsStudentAndSupervisorOutsideCurrentScope() throws Exception {
    var item=completedRecord(student,docx());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.prepareMarkedDownload(actor(otherStudent),item.getId()));
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.prepareMarkedDownload(actor(otherTeacher),item.getId()));
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.prepareMarkedDownload(actor(admin),item.getId()));
    assertEquals(0,storage.opens);
  }

  @Test void markedDownloadRechecksTeacherAndPasswordBeforeOpeningStorage() throws Exception {
    var item=completedRecord(student,docx());
    var teacherPlan=service.prepareMarkedDownload(actor(teacher),item.getId());
    var studentPlan=service.prepareMarkedDownload(actor(student),item.getId());
    student.updateProfile(student.getName(),student.getMajor(),otherTeacher.getId());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.openMarkedDownload(teacherPlan));
    student.changePassword("new-password-hash",false);
    assertApi(HttpStatus.UNAUTHORIZED,"SESSION_EXPIRED",()->service.openMarkedDownload(studentPlan));
    assertEquals(0,storage.opens);
  }

  @Test void markedDownloadRechecksTeacherAfterPreparingDocument() throws Exception {
    var item=completedRecord(student,docx());
    Set<Path> tempBefore=markedTempDirectories();
    var plan=service.prepareMarkedDownload(actor(teacher),item.getId());
    storage.onClose=()->student.updateProfile(student.getName(),student.getMajor(),otherTeacher.getId());
    assertApi(HttpStatus.FORBIDDEN,"FORBIDDEN",()->service.openMarkedDownload(plan));
    assertEquals(1,storage.opens);assertEquals(1,storage.closes);
    assertEquals(tempBefore,markedTempDirectories());
  }

  @Test void markedDownloadRechecksPasswordAfterPreparingDocument() throws Exception {
    var item=completedRecord(student,docx());
    Set<Path> tempBefore=markedTempDirectories();
    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    storage.onClose=()->student.changePassword("new-password-hash",false);
    assertApi(HttpStatus.UNAUTHORIZED,"SESSION_EXPIRED",()->service.openMarkedDownload(plan));
    assertEquals(1,storage.opens);assertEquals(1,storage.closes);
    assertEquals(tempBefore,markedTempDirectories());
  }

  @Test void markedDownloadRejectsCorruptPersistedArtifactSizeAndHash() throws Exception {
    byte[] original=docx();var item=completedRecord(student,original);
    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    byte[] marked=storage.objects.get(markedKey(item));
    byte[] changed=marked.clone();changed[changed.length-1]^=1;
    storage.objects.put(markedKey(item),changed);
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"MARKED_INTEGRITY_FAILED",()->service.openMarkedDownload(plan));
    storage.objects.put(markedKey(item),Arrays.copyOf(marked,marked.length-1));
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"MARKED_INTEGRITY_FAILED",()->service.openMarkedDownload(plan));
    storage.objects.put(markedKey(item),marked);storage.metadataSize=1L;
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"MARKED_INTEGRITY_FAILED",()->service.openMarkedDownload(plan));
    assertEquals(3,storage.opens);assertEquals(3,storage.closes);
    assertEquals(HandbookStatus.SUCCESS,item.getStatus());
  }

  @Test void legacySuccessWithoutArtifactManifestStillUsesOriginalAndSavedResult() throws Exception {
    byte[] original=docx();var item=legacyCompletedRecord(student,original);
    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    try(var downloaded=service.openMarkedDownload(plan)) {
      assertArrayEquals(original,downloaded.stream().readAllBytes());
    }
    assertEquals(1,storage.opens);
    assertArrayEquals(original,storage.objects.get(item.getStorageDirectory()+"/original.docx"));
  }

  @Test void legacyMarkedDownloadStillRejectsCorruptOriginal() throws Exception {
    byte[] original=docx();var item=legacyCompletedRecord(student,original);
    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    byte[] changed=original.clone();changed[changed.length-1]^=1;
    storage.objects.put(item.getStorageDirectory()+"/original.docx",changed);
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"ORIGINAL_INTEGRITY_FAILED",()->service.openMarkedDownload(plan));
    assertEquals(1,storage.opens);assertEquals(1,storage.closes);
  }

  @Test void markedDownloadStorageFailureIsRecoverableWithoutChangingResult() throws Exception {
    var item=completedRecord(student,docx());var result=item.getResult();storage.failGet=true;
    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    assertApi(HttpStatus.SERVICE_UNAVAILABLE,"STORAGE_UNAVAILABLE",()->service.openMarkedDownload(plan));
    assertEquals(HandbookStatus.SUCCESS,item.getStatus());assertSame(result,item.getResult());
    storage.failGet=false;
    try(var downloaded=service.openMarkedDownload(plan)) {assertTrue(downloaded.size()>0);}
  }

  @Test void markedDownloadCopyInterruptionIsRecoverableAndPreservesInterruptAndResources() throws Exception {
    var item=completedRecord(student,docx());var result=item.getResult();
    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    Set<Path> tempBefore=markedTempDirectories();storage.interruptRead=true;
    try {
      assertApi(HttpStatus.SERVICE_UNAVAILABLE,"MARKED_GENERATION_TIMEOUT",()->service.openMarkedDownload(plan));
      assertTrue(Thread.currentThread().isInterrupted());
    } finally {
      Thread.interrupted();
      storage.interruptRead=false;
    }
    assertEquals(1,storage.opens);assertEquals(1,storage.closes);
    assertEquals(tempBefore,markedTempDirectories());
    assertEquals(HandbookStatus.SUCCESS,item.getStatus());assertSame(result,item.getResult());
    try(var first=service.openMarkedDownload(plan)) {assertTrue(first.size()>0);}
    try(var second=service.openMarkedDownload(plan)) {assertTrue(second.size()>0);}
    assertEquals(tempBefore,markedTempDirectories());
  }

  @Test void markedDownloadKeepsGenerationSlotUntilStreamClose() throws Exception {
    var item=completedRecord(student,docx());
    var plan=service.prepareMarkedDownload(actor(student),item.getId());
    Set<Path> tempBefore=markedTempDirectories();
    ObjectStorage.StoredObject first=service.openMarkedDownload(plan);
    try {
      assertApi(HttpStatus.SERVICE_UNAVAILABLE,"MARKED_GENERATION_BUSY",()->service.openMarkedDownload(plan));

      first.stream().close();
      first.stream().close();

      try(ObjectStorage.StoredObject second=service.openMarkedDownload(plan)) {
        assertTrue(second.size()>0);
      }
    } finally {
      first.stream().close();
    }
    assertEquals(tempBefore,markedTempDirectories());
  }

  private HandbookInspection completedRecord(User owner,byte[] original) throws Exception {
    var item=new HandbookInspection(UUID.randomUUID(),owner.getId(),"handbook.docx",original.length,
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original)),Instant.now());
    item.confirmUploaded(Instant.now());item.claim(Instant.now());
    var fail=new HandbookResult.Issue("HB-TASK-01","论文题目",HandbookResult.RuleStatus.FAIL,"缺少任务书题目","任务书 / 论文题目");
    var pass=new HandbookResult.Issue("HB-02","Checked",HandbookResult.RuleStatus.PASS,"Valid","body");
    var task=new HandbookResult.Material(HandbookResult.MaterialType.TASK_ASSIGNMENT,"Task",HandbookResult.Recognition.FOUND,
        HandbookResult.Coverage.CHECKED,1,List.of(fail));
    var proposal=new HandbookResult.Material(HandbookResult.MaterialType.PROPOSAL,"Proposal",HandbookResult.Recognition.FOUND,
        HandbookResult.Coverage.CHECKED,0,List.of(pass));
    var result=new HandbookResult("1.0","handbook-2026-12-v1",HandbookResult.Overall.HAS_ISSUES,1,0,List.of(task,proposal));
    byte[] marked=generateMarked(original,result);
    var artifact=new HandbookMarkedArtifact(1,marked.length,
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(marked)));
    item.succeed(result,artifact,Instant.now());
    records.put(item.getId(),item);storage.objects.put(item.getStorageDirectory()+"/original.docx",original);
    storage.objects.put(markedKey(item),marked);return item;
  }

  private HandbookInspection legacyCompletedRecord(User owner,byte[] original) throws Exception {
    var item=new HandbookInspection(UUID.randomUUID(),owner.getId(),"handbook.docx",original.length,
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original)),Instant.now());
    item.confirmUploaded(Instant.now());item.claim(Instant.now());
    var pass=new HandbookResult.Issue("HB-01","Checked",HandbookResult.RuleStatus.PASS,"Valid","body");
    var task=new HandbookResult.Material(HandbookResult.MaterialType.TASK_ASSIGNMENT,"Task",HandbookResult.Recognition.FOUND,
        HandbookResult.Coverage.CHECKED,0,List.of(pass));
    var proposal=new HandbookResult.Material(HandbookResult.MaterialType.PROPOSAL,"Proposal",HandbookResult.Recognition.FOUND,
        HandbookResult.Coverage.CHECKED,0,List.of(pass));
    var result=new HandbookResult("1.0","handbook-2026-12-v1",HandbookResult.Overall.NO_ISSUES_IN_CHECKED_SCOPE,0,0,List.of(task,proposal));
    byte[] artifactBytes=generateMarked(original,result);
    item.succeed(result,new HandbookMarkedArtifact(1,artifactBytes.length,
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(artifactBytes))),Instant.now());
    ReflectionTestUtils.setField(item,"markedArtifactAttempt",null);
    ReflectionTestUtils.setField(item,"markedArtifactSize",null);
    ReflectionTestUtils.setField(item,"markedArtifactSha256",null);
    records.put(item.getId(),item);storage.objects.put(item.getStorageDirectory()+"/original.docx",original);return item;
  }

  private static String markedKey(HandbookInspection item) {
    return item.getStorageDirectory()+"/marked/attempt-1/marked.docx";
  }

  private byte[] generateMarked(byte[] original,HandbookResult result) throws Exception {
    Path directory=Files.createTempDirectory("handbook-service-test-");
    Path source=directory.resolve("original.docx"),marked=directory.resolve("marked.docx");
    try {
      Files.write(source,original);
      new HandbookMarkedDocument().generate(source,marked,result);
      return Files.readAllBytes(marked);
    } finally {
      try(var files=Files.walk(directory)) {
        for(Path path:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
      }
    }
  }

  private static Map<String,byte[]> zipEntries(byte[] document) throws IOException {
    Map<String,byte[]> entries=new HashMap<>();
    try(var zip=new ZipInputStream(new ByteArrayInputStream(document))) {
      for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) entries.put(entry.getName(),zip.readAllBytes());
    }
    return entries;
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
  private static Set<Path> markedTempDirectories() throws IOException {
    Path temp=Path.of(System.getProperty("java.io.tmpdir"));
    try(var paths=Files.list(temp)) {
      return paths.filter(path->path.getFileName().toString().startsWith("handbook-marked-")).collect(java.util.stream.Collectors.toSet());
    }
  }
  private static MockMultipartFile file(String name,byte[] bytes){return new MockMultipartFile("file",name,HandbookFiles.DOCX,bytes);}
  private static void assertApi(HttpStatus status,String code,org.junit.jupiter.api.function.Executable action) {
    var error=assertThrows(ApiException.class,action);assertEquals(status,error.status());assertEquals(code,error.code());
  }
  private static byte[] docx() throws IOException {
    try(var document=new XWPFDocument();var output=new ByteArrayOutputStream()) {
      document.createParagraph().createRun().setText("合订手册");
      document.write(output);
      return output.toByteArray();
    }
  }
  private static final class Transactions implements PlatformTransactionManager {
    int commits,failCommit;
    @Override public TransactionStatus getTransaction(TransactionDefinition definition){return new SimpleTransactionStatus();}
    @Override public void commit(TransactionStatus status){if(++commits==failCommit)throw new TransactionSystemException("unknown commit receipt");}
    @Override public void rollback(TransactionStatus status){}
  }
  private static final class Storage implements ObjectStorage {
    final Map<String,byte[]> objects=new HashMap<>();final List<String> deleted=new ArrayList<>();
    boolean failPut,failGet,interruptRead;int opens,closes;Long metadataSize;Runnable onClose=()->{};
    @Override public void put(String key,InputStream content,long size,String type) throws IOException {
      objects.put(key,content.readAllBytes());if(failPut)throw new IOException("simulated partial COS failure");
    }
    @Override public StoredObject get(String key) throws IOException {
      opens++;if(failGet)throw new IOException("simulated COS read failure");
      byte[] data=Objects.requireNonNull(objects.get(key));
      return new StoredObject(new ByteArrayInputStream(data){
        @Override public synchronized int read(byte[] target,int offset,int length) {
          int count=super.read(target,offset,length);
          if(interruptRead)Thread.currentThread().interrupt();
          return count;
        }
        @Override public void close()throws IOException{super.close();closes++;onClose.run();}
      },metadataSize==null?data.length:metadataSize);
    }
    @Override public Optional<StoredMetadata> head(String key) {return Optional.empty();}
    @Override public void deletePrefix(String prefix){deleted.add(prefix);objects.keySet().removeIf(key->key.startsWith(prefix));}
  }
}
