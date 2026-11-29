package cn.luwneshacha.platform.teacher;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.luwneshacha.platform.account.Role;
import cn.luwneshacha.platform.account.User;
import cn.luwneshacha.platform.account.UserRepository;
import cn.luwneshacha.platform.auth.CurrentUser;
import cn.luwneshacha.platform.common.ApiException;
import cn.luwneshacha.platform.common.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

/** Public service/JSON mapping and access behavior only; aggregation is tested with real PostgreSQL. */
class TeacherInsightsReachCountServiceTest {
  private final UserRepository users = mock(UserRepository.class);
  private final TeacherInsightsRepository rows = mock(TeacherInsightsRepository.class);
  private final User teacher = new User("teacher42", "hash", Role.TEACHER, "教师", null, null, false);
  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
  private TeacherInsightsService service;

  @BeforeEach void setup() {
    ReflectionTestUtils.setField(teacher, "id", 42L);
    when(users.findById(42L)).thenReturn(Optional.of(teacher));
    when(users.findAll(org.mockito.ArgumentMatchers.<Specification<User>>any(), any(Pageable.class))).thenReturn(Page.empty());
    when(rows.latestReviewSummary(anyLong(), nullable(Integer.class), anyBoolean(), any(Instant.class)))
        .thenReturn(List.<Object[]>of(new Object[] {3L, 3L, 0L, 1L, 1L, 1L}));
    service = new TeacherInsightsService(new TeacherStatisticsService(users, mock(TeacherStatisticsRepository.class)), rows, users);
  }

  @Test void exposesDatabaseReachCountsAsIntegersIndependentOfHeatmapAndStudentPage() {
    when(rows.topRuleRows(anyLong(), nullable(Integer.class), anyBoolean(), any(Instant.class), any(Pageable.class)))
        .thenReturn(List.of(new Object[] {"BODY-LINE", "正文行距", 17L, 3L},
            new Object[] {"FIG-CAPTION", "图题", 5L, 1L}));
    JsonNode result = response(null, "ALL");
    JsonNode first = result.path("topRules").get(0), second = result.path("topRules").get(1);
    assertTrue(first.has("affectedStudents"), first.toString());
    assertTrue(first.path("affectedStudents").isIntegralNumber(), first.toString());
    assertEquals(3, first.path("affectedStudents").asLong());
    assertEquals(17, first.path("count").asLong());
    assertEquals("BODY-LINE", first.path("ruleId").asText());
    assertEquals("正文行距", first.path("description").asText());
    assertEquals(1, second.path("affectedStudents").asLong());
    assertEquals(5, second.path("count").asLong());
    assertTrue(result.path("heatmap").path("students").isEmpty());
    assertTrue(result.path("students").path("items").isEmpty());
  }

  @Test void distinguishesLegacyModuleDescriptionsWithoutMergingRulesOrChangingCounts() {
    String legacy = "正文段落字体、字号、首行缩进和行距";
    when(rows.topRuleRows(anyLong(), nullable(Integer.class), anyBoolean(), any(Instant.class), any(Pageable.class)))
        .thenReturn(List.of(new Object[] {"BODY-FONT", legacy, 320L, 12L},
            new Object[] {"BODY-SIZE", legacy, 210L, 9L},
            new Object[] {"BODY-INDENT", legacy, 196L, 8L},
            new Object[] {"BODY-LINE", legacy, 51L, 4L}));

    JsonNode result = response(null, "ALL");
    JsonNode rules = result.path("topRules"), heatmap = result.path("heatmap").path("rules");
    assertEquals(4, rules.size());
    String[] ids = {"BODY-FONT", "BODY-SIZE", "BODY-INDENT", "BODY-LINE"};
    String[] names = {"正文字体", "正文字号", "正文首行缩进", "正文行距"};
    long[] counts = {320L, 210L, 196L, 51L}, reached = {12L, 9L, 8L, 4L};
    for (int index = 0; index < ids.length; index++) {
      assertEquals(ids[index], rules.get(index).path("ruleId").asText());
      assertEquals(names[index], rules.get(index).path("description").asText());
      assertEquals(counts[index], rules.get(index).path("count").asLong());
      assertEquals(reached[index], rules.get(index).path("affectedStudents").asLong());
      assertEquals(ids[index], heatmap.get(index).path("ruleId").asText());
      assertEquals(names[index], heatmap.get(index).path("description").asText());
    }
  }

  @Test void keepsUnknownRulesDistinctAndPreservesTheirSourceDescriptions() {
    when(rows.topRuleRows(anyLong(), nullable(Integer.class), anyBoolean(), any(Instant.class), any(Pageable.class)))
        .thenReturn(List.of(new Object[] {"SCHOOL-NEW-01", "学校新增格式要求", 8L, 3L},
            new Object[] {"SCHOOL-NEW-02", "学校新增格式要求", 5L, 2L},
            new Object[] {"SCHOOL-NEW-03", "", 2L, 1L}));

    JsonNode result = response(null, "ALL");
    JsonNode rules = result.path("topRules"), heatmap = result.path("heatmap").path("rules");
    assertEquals(3, rules.size());
    assertEquals("学校新增格式要求（SCHOOL-NEW-01）", rules.get(0).path("description").asText());
    assertEquals("学校新增格式要求（SCHOOL-NEW-02）", rules.get(1).path("description").asText());
    assertEquals("格式检查（SCHOOL-NEW-03）", rules.get(2).path("description").asText());
    assertEquals(8, rules.get(0).path("count").asLong());
    assertEquals(3, rules.get(0).path("affectedStudents").asLong());
    for (int index = 0; index < rules.size(); index++)
      assertEquals(rules.get(index).path("description"), heatmap.get(index).path("description"));
  }

  @Test void separatesAllScreenshotModuleLabelsWhilePreservingTopTenAndHeatmapLimits() {
    String body = "正文段落字体、字号、首行缩进和行距";
    String page = "四边页边距、正文页码、分节和章节分页";
    String heading = "一级标题居中及一级至三级标题格式、编号空格与三级标题缩进";
    String[] ids = {"BODY-FONT", "PAGE-01", "BODY-SIZE", "BODY-INDENT", "REF-04",
        "FIG-03", "TOC-ENTRY-FONT", "PAGE-04", "HEADING-FONT", "HEADING-SIZE"};
    String[] names = {"正文字体", "页边距", "正文字号", "正文首行缩进", "参考文献著录格式",
        "图号与图题格式", "目录条目字体", "页码范围与连续性", "标题字体", "标题字号"};
    String[] oldDescriptions = {body, page, body, body, "文献编号、类别标识、著录字段、数量、引用及顺序",
        "图号、图题、引用、编号连续性及图题位置", "目录条目字体字号行距", page, heading, heading};
    long[] counts = {320, 232, 210, 196, 90, 59, 58, 51, 42, 36};
    long[] reach = {2, 2, 2, 3, 2, 3, 2, 3, 3, 2};
    var databaseRows = new java.util.ArrayList<Object[]>();
    for (int index = 0; index < ids.length; index++)
      databaseRows.add(new Object[] {ids[index], oldDescriptions[index], counts[index], reach[index]});
    when(rows.topRuleRows(anyLong(), nullable(Integer.class), anyBoolean(), any(Instant.class), any(Pageable.class)))
        .thenReturn(databaseRows);

    JsonNode result = response(null, "ALL");
    JsonNode top = result.path("topRules"), heatmap = result.path("heatmap").path("rules");

    assertEquals(10, top.size());
    assertEquals(8, heatmap.size());
    var labels = new java.util.HashSet<String>();
    for (int index = 0; index < ids.length; index++) {
      assertEquals(ids[index], top.get(index).path("ruleId").asText());
      assertEquals(names[index], top.get(index).path("description").asText());
      assertEquals(counts[index], top.get(index).path("count").asLong());
      assertEquals(reach[index], top.get(index).path("affectedStudents").asLong());
      assertTrue(labels.add(top.get(index).path("description").asText()), names[index]);
      if (index < heatmap.size()) {
        assertEquals(ids[index], heatmap.get(index).path("ruleId").asText());
        assertEquals(names[index], heatmap.get(index).path("description").asText());
      }
    }
  }

  @ParameterizedTest
  @CsvSource(textBlock = """
      COVER-03-FONT, 封面个人信息字体
      COVER-03-SIZE, 封面个人信息字号
      COVER-03-BOLD, 封面个人信息加粗
      COVER-04-FONT, 封面日期字体
      COVER-04-SIZE, 封面日期字号
      COVER-04-BOLD, 封面日期加粗
      ZH-01-SPACING, 中文摘要标题字间空格
      ZH-01-FONT, 中文摘要标题字体
      ZH-01-SIZE, 中文摘要标题字号
      ZH-01-ALIGNMENT, 中文摘要标题对齐
      EN-01-TEXT, 英文摘要标题拼写
      EN-01-BOLD, 英文摘要标题加粗
      EN-01-FONT, 英文摘要标题字体
      EN-01-SIZE, 英文摘要标题字号
      EN-01-ALIGNMENT, 英文摘要标题对齐
      EN-03-BOLD, 英文关键词标签加粗
      EN-03-FORMAT, 英文关键词分隔
      EN-03-ALIGNMENT, 英文关键词换行对齐
      TOC-01-SPACING, 目录标题字间空格
      TOC-01-BLANK, 目录标题后空行
      TOC-01-LINE, 目录标题行距
      TOC-01-FONT, 目录标题字体
      TOC-01-SIZE, 目录标题字号
      TOC-01-ALIGNMENT, 目录标题对齐
      HEAD-02-SPACING, 二级标题编号空格
      HEAD-03-SPACING, 三级标题编号空格
      HEADING-FONT, 标题字体
      HEADING-SIZE, 标题字号
      HEADING-LINE, 标题行距
      PAGE-01, 页边距
      PAGE-03, 章节分页
      PAGE-04, 页码范围与连续性
      PAGE-05, 页码字体字号与对齐
      """)
  void distinguishesPreviouslyAmbiguousRulesRegardlessOfStoredDescription(String ruleId, String expected) {
    for (String storedDescription : List.of("旧版模块总说明", expected)) {
      when(rows.topRuleRows(anyLong(), nullable(Integer.class), anyBoolean(), any(Instant.class), any(Pageable.class)))
          .thenReturn(List.<Object[]>of(new Object[] {ruleId, storedDescription, 17L, 3L}));

      JsonNode result = response(null, "ALL");
      assertEquals(ruleId, result.path("topRules").get(0).path("ruleId").asText());
      assertEquals(expected, result.path("topRules").get(0).path("description").asText());
      assertEquals(expected, result.path("heatmap").path("rules").get(0).path("description").asText());
      assertEquals(17, result.path("topRules").get(0).path("count").asLong());
      assertEquals(3, result.path("topRules").get(0).path("affectedStudents").asLong());
    }
  }

  @ParameterizedTest
  @CsvSource({"2023,30,2023,false,30", "UNSET,90,,true,90", ",ALL,,false,0"})
  void forwardsCurrentTeacherAndExistingGradeDateAndTopTenFilters(String grade, String range,
      Integer year, boolean unset, int days) {
    response(grade, range);
    Instant since = days == 0 ? Instant.EPOCH : LocalDate.now(ZoneId.of("Asia/Shanghai"))
        .minusDays(days - 1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
    verify(rows).topRuleRows(eq(42L), eq(year), eq(unset), eq(since),
        argThat(limit -> limit.getPageNumber() == 0 && limit.getPageSize() == 10));
  }

  @Test void rejectsForgedTeacherRoleAndRevokedAccountBeforeQueryingStatistics() {
    var current = CurrentUser.from(teacher);
    for (Role role : List.of(Role.STUDENT, Role.ADMIN)) {
      User stored = new User("changedrole", "hash", role, "当前角色", null, null, false);
      ReflectionTestUtils.setField(stored, "id", 42L);
      when(users.findById(42L)).thenReturn(Optional.of(stored));
      assertEquals(403, assertThrows(ApiException.class, () -> service.insights(current, null, "ALL", 1, 20)).status().value());
    }
    when(users.findById(42L)).thenReturn(Optional.of(teacher));
    teacher.setActive(false);
    assertEquals(401, assertThrows(ApiException.class, () -> service.insights(current, null, "ALL", 1, 20)).status().value());
    assertEquals(401, assertThrows(ApiException.class, () -> service.insights(null, null, "ALL", 1, 20)).status().value());
    verifyNoInteractions(rows);
  }

  private JsonNode response(String grade, String range) {
    return json.valueToTree(ApiResponse.ok(service.insights(CurrentUser.from(teacher), grade, range, 1, 20))).path("data");
  }
}
