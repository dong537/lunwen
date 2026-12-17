package cn.luwneshacha.platform.handbook;

import static cn.luwneshacha.platform.handbook.HandbookResult.*;
import static org.junit.jupiter.api.Assertions.*;

import cn.luwneshacha.platform.account.Role;
import cn.luwneshacha.platform.account.User;
import cn.luwneshacha.platform.account.UserRepository;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiException;
import cn.luwneshacha.platform.storage.ObjectStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Real Flyway/PostgreSQL/Hibernate round trips; only the external object store is isolated. */
@DataJpaTest(showSql=false,properties={"spring.jpa.hibernate.ddl-auto=validate","logging.level.org.hibernate.SQL=OFF"})
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes=HandbookPersistenceIntegrationTest.TestApplication.class)
@Transactional(propagation=Propagation.NOT_SUPPORTED)
@Testcontainers
class HandbookPersistenceIntegrationTest {
  private static final Instant NOW=Instant.parse("2026-12-02T01:02:03.123456789Z");
  private static final Duration LEASE=Duration.ofMinutes(18);
  private static final String SHA="a".repeat(64);

  @SpringBootConfiguration @EnableAutoConfiguration
  @EntityScan(basePackageClasses={User.class,HandbookInspection.class})
  @EnableJpaRepositories(basePackageClasses={UserRepository.class,HandbookInspectionRepository.class})
  static class TestApplication {}

  @Container static final PostgreSQLContainer<?> DATABASE=new PostgreSQLContainer<>("postgres:16-alpine")
      .withStartupTimeout(Duration.ofSeconds(30)).withStartupAttempts(2);
  @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url",DATABASE::getJdbcUrl);
    properties.add("spring.datasource.username",DATABASE::getUsername);
    properties.add("spring.datasource.password",DATABASE::getPassword);
  }

  @Autowired HandbookInspectionRepository inspections;
  @Autowired UserRepository users;
  @Autowired PlatformTransactionManager transactions;
  @Autowired JdbcTemplate jdbc;
  @PersistenceContext EntityManager entityManager;
  TransactionTemplate transaction;
  HandbookTasks tasks;
  User student,teacher,otherTeacher,admin;

  @BeforeEach void setup() {
    inspections.deleteAllInBatch();
    jdbc.execute("truncate table sys_user cascade");
    teacher=users.save(new User("handbookteacher","hash",Role.TEACHER,"教师甲",null,null,false));
    otherTeacher=users.save(new User("handbookother","hash",Role.TEACHER,"教师乙",null,null,false));
    student=users.save(new User("handbookstudent","hash",Role.STUDENT,"学生","计算机",teacher.getId(),false));
    admin=users.save(new User("handbookadmin","hash",Role.ADMIN,"管理员",null,null,false));
    transaction=new TransactionTemplate(transactions);
    tasks=new HandbookTasks(inspections,transactions,new HandbookProperties(true,LEASE));
  }

  @Test void reservationConfirmationClaimAndSuccessRoundTripVersionedTwoMaterialJsonb() throws Exception {
    UUID id=reserve();
    var reserved=reload(id);
    assertEquals(HandbookStatus.PENDING,reserved.getStatus());
    assertFalse(reserved.isOriginalAvailable());
    assertEquals(0,reserved.getAttempts());
    assertNull(reserved.getResult());
    assertTrue(tasks.claim(NOW.plusSeconds(1)).isEmpty());

    confirm(id);
    var claim=tasks.claim(NOW.plusSeconds(2)).orElseThrow();
    assertEquals(id,claim.id());
    assertEquals(1,claim.attempt());
    assertEquals(NOW.plusSeconds(2).truncatedTo(ChronoUnit.MICROS),claim.startedAt());
    var processing=reload(id);
    assertEquals(HandbookStatus.PROCESSING,processing.getStatus());
    assertEquals(claim.startedAt(),processing.getStartedAt());
    assertTrue(processing.owns(claim.attempt(),claim.startedAt(),claim.startedAt().plusSeconds(1),LEASE));

    var expected=checkedResult();
    Instant completed=claim.startedAt().plusSeconds(3);
    var artifact=artifact(claim);
    assertTrue(tasks.succeed(claim,expected,artifact,completed));
    var saved=reload(id);
    assertEquals(HandbookStatus.SUCCESS,saved.getStatus());
    assertTrue(saved.isOriginalAvailable());
    assertEquals(completed,saved.getCompletedAt());
    assertEquals(expected,saved.getResult());
    assertEquals(artifact,saved.getMarkedArtifact());
    assertNotSame(expected,saved.getResult());
    assertEquals(Set.of(MaterialType.TASK_ASSIGNMENT,MaterialType.PROPOSAL),
        saved.getResult().materials().stream().map(Material::type).collect(java.util.stream.Collectors.toSet()));
    assertEquals(2,saved.getResult().problemCount());
    assertEquals(2,saved.getResult().reviewCount());

    var row=jdbc.queryForMap("select result_schema_version,ruleset_version,result::text as result_json,marked_artifact_attempt,marked_artifact_size,marked_artifact_sha256 from handbook_inspection where id=?",id);
    assertEquals("1.0",row.get("result_schema_version"));
    assertEquals(HandbookResult.CURRENT_RULESET_VERSION,row.get("ruleset_version"));
    assertEquals(artifact.attempt(),((Number)row.get("marked_artifact_attempt")).intValue());
    assertEquals(artifact.size(),((Number)row.get("marked_artifact_size")).longValue());
    assertEquals(artifact.sha256(),row.get("marked_artifact_sha256"));
    var json=new ObjectMapper().readTree((String)row.get("result_json"));
    assertEquals("1.0",json.path("schemaVersion").textValue());
    assertEquals(HandbookResult.CURRENT_RULESET_VERSION,json.path("rulesetVersion").textValue());
    assertEquals(2,json.path("materials").size());
    assertEquals(2,json.path("problemCount").intValue());
    assertEquals(2,json.path("reviewCount").intValue());
    assertFalse(tasks.succeed(claim,expected,artifact,completed.plusSeconds(1)));
    assertFalse(tasks.fail(claim,false,"LATE_FAILURE","迟到的失败",completed.plusSeconds(1)));
    assertEquals(expected,reload(id).getResult());
  }

  @Test void expiredAttemptAndWrongMicrosecondTokenCannotOverwriteNewAttempt() {
    UUID id=reserve();confirm(id);
    var first=tasks.claim(NOW.plusSeconds(2)).orElseThrow();
    assertTrue(tasks.claim(first.startedAt().plus(LEASE)).isEmpty());
    var second=tasks.claim(first.startedAt().plus(LEASE).plusNanos(1000)).orElseThrow();
    assertEquals(2,second.attempt());
    assertEquals(second.startedAt(),reload(id).getStartedAt());
    Instant completed=second.startedAt().plusSeconds(1);
    var firstArtifact=artifact(first);
    var secondArtifact=artifact(second);
    assertFalse(tasks.succeed(first,checkedResult(),firstArtifact,completed));
    assertFalse(tasks.fail(first,false,"STALE_FAILURE","旧任务失败",completed));
    var wrongTime=new HandbookTasks.Claim(second.id(),second.directory(),second.attempt(),
        second.startedAt().plusNanos(1),second.fileSize(),second.sha256());
    assertFalse(tasks.succeed(wrongTime,checkedResult(),secondArtifact,completed));
    var wrongAttempt=new HandbookTasks.Claim(second.id(),second.directory(),first.attempt(),
        second.startedAt(),second.fileSize(),second.sha256());
    assertFalse(tasks.succeed(wrongAttempt,checkedResult(),firstArtifact,completed));
    assertEquals(HandbookStatus.PROCESSING,reload(id).getStatus());
    assertNull(reload(id).getResult());
    assertTrue(tasks.succeed(second,checkedResult(),secondArtifact,completed));
    assertEquals(checkedResult(),reload(id).getResult());
  }

  @Test void missingAndAmbiguousMaterialsKeepNullCountsAndIncompleteConclusionAfterReload() {
    for(Recognition recognition:List.of(Recognition.NOT_FOUND,Recognition.AMBIGUOUS)) {
      UUID id=reserve();confirm(id);
      var claim=tasks.claim(NOW.plusSeconds(2)).orElseThrow();
      var unavailable=new Material(MaterialType.PROPOSAL,"开题报告",recognition,Coverage.UNAVAILABLE,null,
          List.of(issue("HB-STRUCTURE",RuleStatus.REVIEW,"开题报告无法唯一识别","开题报告")));
      var expected=new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.INCOMPLETE,0,1,
          List.of(checked(MaterialType.TASK_ASSIGNMENT,"任务书",List.of(issue("HB-TASK-01",RuleStatus.PASS,"已填写","任务书 / 论文题目"))),unavailable));
      assertTrue(tasks.succeed(claim,expected,artifact(claim),claim.startedAt().plusSeconds(1)));
      var saved=reload(id).getResult();
      assertEquals(expected,saved);
      assertEquals(Overall.INCOMPLETE,saved.overall());
      assertNull(saved.materials().get(1).problemCount());
      assertEquals(recognition,saved.materials().get(1).recognition());
      assertEquals(Coverage.UNAVAILABLE,saved.materials().get(1).coverage());
      assertEquals(1,saved.reviewCount());
    }
  }

  @Test void migratedTableUsesJsonbAndRejectsImpossibleLifecycleRows() {
    assertEquals(1,jdbc.queryForObject("select count(*) from flyway_schema_history where version='8' and success",Integer.class));
    assertEquals("jsonb",jdbc.queryForObject("select data_type from information_schema.columns where table_schema=current_schema() and table_name='handbook_inspection' and column_name='result'",String.class));
    assertEquals("integer",jdbc.queryForObject("select data_type from information_schema.columns where table_schema=current_schema() and table_name='handbook_inspection' and column_name='marked_artifact_attempt'",String.class));
    UUID id=reserve();
    assertThrows(DataIntegrityViolationException.class,()->jdbc.update("update handbook_inspection set status='SUCCESS',completed_at=? where id=?",java.sql.Timestamp.from(NOW),id));
    assertThrows(DataIntegrityViolationException.class,()->jdbc.update("update handbook_inspection set status='PROCESSING',attempts=1,started_at=? where id=?",java.sql.Timestamp.from(NOW),id));
    assertEquals(HandbookStatus.PENDING,reload(id).getStatus());
    assertFalse(reload(id).isOriginalAvailable());
  }

  @Test void currentDatabaseTeacherRelationshipControlsHistoryDetailsAndQueuedDownload() throws Exception {
    UUID id=reserve();confirm(id);
    var storage=new ReadBoundary();
    var service=new HandbookService(inspections,users,storage,new HandbookInspector(),new HandbookMarkedDocument(),transactions);
    var previous=CurrentUser.from(teacher);
    assertEquals(id.toString(),service.detail(previous,id).id());
    assertEquals(1,service.studentHistory(previous,student.getId(),1,20).total());
    var plan=service.prepareDownload(previous,id);

    transaction.executeWithoutResult(tx->{
      var assigned=users.findByIdForUpdate(student.getId()).orElseThrow();
      assigned.updateProfile(assigned.getName(),assigned.getMajor(),otherTeacher.getId());
      users.saveAndFlush(assigned);entityManager.clear();
    });
    assertForbidden(()->service.detail(previous,id));
    assertForbidden(()->service.studentHistory(previous,student.getId(),1,20));
    assertForbidden(()->service.openDownload(plan));
    assertForbidden(()->service.detail(CurrentUser.from(admin),id));
    assertEquals(0,storage.opens);
    var current=CurrentUser.from(otherTeacher);
    assertEquals(id.toString(),service.detail(current,id).id());
    assertEquals(1,service.studentHistory(current,student.getId(),1,20).total());
    try(var original=service.openDownload(service.prepareDownload(current,id))) {
      assertArrayEquals(new byte[]{1,2,3},original.stream().readAllBytes());
    }
    assertEquals(1,storage.opens);
  }

  private UUID reserve() {
    var item=new HandbookInspection(UUID.randomUUID(),student.getId(),"合订手册.docx",3,SHA,NOW);
    inspections.saveAndFlush(item);return item.getId();
  }
  private void confirm(UUID id) {
    transaction.executeWithoutResult(tx->{
      var item=inspections.findByIdForUpdate(id).orElseThrow();
      item.confirmUploaded(NOW.plusSeconds(1));inspections.saveAndFlush(item);entityManager.clear();
    });
  }
  private HandbookInspection reload(UUID id) {
    return transaction.execute(tx->{entityManager.clear();return inspections.findById(id).orElseThrow();});
  }
  private static HandbookMarkedArtifact artifact(HandbookTasks.Claim claim) {
    return new HandbookMarkedArtifact(claim.attempt(),1,SHA);
  }
  private static HandbookResult checkedResult() {
    return new HandbookResult("1.0",HandbookResult.CURRENT_RULESET_VERSION,Overall.HAS_ISSUES,2,2,List.of(
        checked(MaterialType.TASK_ASSIGNMENT,"任务书",List.of(
            issue("HB-TASK-01",RuleStatus.PASS,"已填写","任务书 / 论文题目"),
            issue("HB-TASK-02",RuleStatus.FAIL,"内容为空","任务书 / 研究的主要内容"),
            issue("HB-TASK-07",RuleStatus.REVIEW,"图片签名无法确认真实性","任务书 / 学生签名"))),
        checked(MaterialType.PROPOSAL,"开题报告",List.of(
            issue("HB-PROP-01",RuleStatus.FAIL,"论文题目不能为空","开题报告 / 论文题目"),
            issue("HB-PROP-02",RuleStatus.PASS,"已填写","开题报告 / 文献综述"),
            issue("HB-PROP-06",RuleStatus.REVIEW,"图片签名无法确认真实性","开题报告 / 学生签名")))));
  }
  private static Material checked(MaterialType type,String name,List<Issue> issues) {
    return new Material(type,name,Recognition.FOUND,Coverage.CHECKED,
        (int)issues.stream().filter(issue->issue.status()==RuleStatus.FAIL).count(),issues);
  }
  private static Issue issue(String code,RuleStatus status,String message,String location) {
    return new Issue(code,"手册检查",status,message,location);
  }
  private static void assertForbidden(org.junit.jupiter.api.function.Executable action) {
    var error=assertThrows(ApiException.class,action);
    assertEquals(HttpStatus.FORBIDDEN,error.status());assertEquals("FORBIDDEN",error.code());
  }
  private static class ReadBoundary implements ObjectStorage {
    int opens;
    @Override public void put(String key,InputStream content,long size,String contentType) {fail("本测试不上传对象");}
    @Override public StoredObject get(String key) {
      assertTrue(key.matches("handbooks/[0-9a-f-]{36}/original\\.docx"));
      opens++;return new StoredObject(new ByteArrayInputStream(new byte[]{1,2,3}),3);
    }
    @Override public Optional<StoredMetadata> head(String key) {return Optional.empty();}
    @Override public void deletePrefix(String prefix) {fail("本测试不删除对象");}
  }
}
