package cn.luwneshacha.thesis.document;

import java.util.List;

public record ReferenceParseResult(
    List<ReferenceEntryModel> entries,
    List<UnparsedReference> unparsed) {
  public ReferenceParseResult {
    entries = List.copyOf(entries);
    unparsed = List.copyOf(unparsed);
  }
}
