package cn.luwneshacha.thesis.document;

import java.util.List;

/** Read-only paragraph formatting evidence consumed by the shared checker. */
public interface ParagraphFormatting {
  List<RunModel> runs();

  Integer firstLineIndentTwips();

  Integer firstLineChars();

  Integer leftIndentTwips();

  Integer leftIndentChars();

  Integer rightIndentTwips();

  Integer hangingIndentTwips();

  Integer hangingIndentChars();

  Integer lineTwips();

  String lineRule();

  SourceAddress source();

  boolean firstLineEvidenceInvalid();

  boolean hangingEvidenceInvalid();

  boolean leftEvidenceInvalid();

  boolean lineSpacingEvidenceInvalid();
}
