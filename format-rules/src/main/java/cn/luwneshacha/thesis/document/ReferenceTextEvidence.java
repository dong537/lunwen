package cn.luwneshacha.thesis.document;

import java.util.Objects;

/** One unmodified source paragraph offered to the shared bibliography parser. */
public record ReferenceTextEvidence(
    String text,
    SourceAddress source,
    String numberingLabel,
    Integer numberingSeparatorSpaces,
    Integer numberingFormatTrailingSpaces,
    boolean automaticNumbering,
    boolean uncertain,
    String numberingSuffix) {
  public ReferenceTextEvidence(String text, SourceAddress source, String numberingLabel,
      Integer numberingSeparatorSpaces, Integer numberingFormatTrailingSpaces,
      boolean automaticNumbering, boolean uncertain) {
    this(text, source, numberingLabel, numberingSeparatorSpaces, numberingFormatTrailingSpaces,
        automaticNumbering, uncertain, null);
  }

  public ReferenceTextEvidence {
    text = text == null ? "" : text;
    Objects.requireNonNull(source, "source");
  }
}
