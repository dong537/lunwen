package cn.luwneshacha.thesis.document;

/** Read-only semantic evidence used to classify and check a heading paragraph. */
public interface HeadingFormatting extends ParagraphFormatting {
  Integer outlineLevel();

  String alignment();

  String paragraphStyleId();

  String paragraphStyleName();

  boolean automaticNumberingActive();

  String numberingLabel();
}
