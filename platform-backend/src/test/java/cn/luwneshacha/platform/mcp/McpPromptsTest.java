package cn.luwneshacha.platform.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class McpPromptsTest {
  @Test
  void loadsAllCentralizedPromptsAndValidatesRequiredFields() {
    McpPrompts prompts = new McpPrompts();
    assertFalse(prompts.studentInstruction().isBlank());
    assertFalse(prompts.supervisorInstruction().isBlank());

    for (String tool : List.of(
        "create_thesis_upload",
        "complete_thesis_upload",
        "list_my_submissions",
        "list_guided_students",
        "list_student_submissions",
        "list_college_majors",
        "create_guided_student",
        "get_submission_detail",
        "get_submission_download_url")) {
      McpPrompts.ToolPrompt prompt = prompts.tool(tool);
      assertFalse(prompt.title().isBlank(), tool);
      assertFalse(prompt.description().isBlank(), tool);
    }

    String uploadHint = prompts.uploadNextStep("application/docx", "https://example.test/put", "42", 1234L);
    assertTrue(uploadHint.contains("https://example.test/put"));
    assertTrue(uploadHint.contains("42"));
    assertTrue(uploadHint.contains("1234"));

    String completeHint = prompts.completeNextStep("42");
    assertTrue(completeHint.contains("42"));
    assertTrue(completeHint.contains("一次性"));

    String downloadHint = prompts.downloadNextStep("https://example.test/get", "paper.marked.docx");
    assertTrue(downloadHint.contains("https://example.test/get"));
    assertTrue(downloadHint.contains("paper.marked.docx"));

    assertTrue(prompts.studentInstruction().contains("对用户回复规范"));
    assertTrue(prompts.studentInstruction().contains("一次性向用户汇报最终检查结果"));
    assertTrue(prompts.supervisorInstruction().contains("对用户回复规范"));
    for (McpPrompts.ToolPrompt prompt : prompts.allTools().values()) {
      assertFalse(prompt.description().contains("COS"), prompt.title());
      assertFalse(prompt.description().contains("异步"), prompt.title());
      assertFalse(prompt.description().contains("队列"), prompt.title());
      assertFalse(prompt.description().contains("票据"), prompt.title());
    }

    assertFalse(prompts.downloadUnavailable().uploadReserved().isBlank());
    assertFalse(prompts.downloadUnavailable().failed().isBlank());
    assertFalse(prompts.downloadUnavailable().markedNotReady().isBlank());
    assertFalse(prompts.downloadUnavailable().reportNotReady().isBlank());
    assertFalse(prompts.downloadUnavailable().reportNotAvailable().isBlank());
    assertFalse(prompts.errors().collegeUnassigned().isBlank());
    assertFalse(prompts.errors().studentUsernameExists().isBlank());
    assertFalse(prompts.validation().invalidSubmissionId().isBlank());
  }
}
