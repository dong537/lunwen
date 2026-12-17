package cn.luwneshacha.thesis.document;

/** Parsed bibliographic fields and their exact range in the inspected source paragraph. */
public record ReferenceEntryModel(
    SourceAddress source,
    String number,
    String text,
    String category,
    boolean needsReview,
    String authorText,
    String titleText,
    String sourceText,
    String yearText,
    String pagesText,
    String accessDateText,
    String urlText,
    Integer numberingSeparatorSpaces,
    Integer numberingFormatTrailingSpaces,
    boolean automaticNumbering,
    String numberingSuffix,
    boolean countUncertain) {
  public ReferenceEntryModel(SourceAddress source, String number, String text, String category,
      boolean needsReview, String authorText, String titleText, String sourceText, String yearText,
      String pagesText, String accessDateText, String urlText, Integer numberingSeparatorSpaces,
      Integer numberingFormatTrailingSpaces, boolean automaticNumbering, boolean countUncertain) {
    this(source, number, text, category, needsReview, authorText, titleText, sourceText, yearText,
        pagesText, accessDateText, urlText, numberingSeparatorSpaces, numberingFormatTrailingSpaces,
        automaticNumbering, null, countUncertain);
  }

  public ReferenceEntryModel(SourceAddress source, String number, String text, String category,
      boolean needsReview, String authorText, String titleText, String sourceText, String yearText,
      String pagesText, String accessDateText, String urlText, Integer numberingSeparatorSpaces,
      Integer numberingFormatTrailingSpaces, boolean automaticNumbering) {
    this(source, number, text, category, needsReview, authorText, titleText, sourceText, yearText,
        pagesText, accessDateText, urlText, numberingSeparatorSpaces, numberingFormatTrailingSpaces,
        automaticNumbering, null, needsReview);
  }
  public ReferenceEntryModel(SourceAddress source, String number, String text,
      String category, boolean needsReview, String authorText, String titleText,
      String sourceText, String yearText, String pagesText) {
    this(source, number, text, category, needsReview, authorText, titleText, sourceText,
        yearText, pagesText, null, null, null, null, false, null, needsReview);
  }

  public ReferenceEntryModel(SourceAddress source, String number, String text,
      String category, boolean needsReview) {
    this(source, number, text, category, needsReview, null, null, null, null, null, null, null,
        null, null, false, null, needsReview);
  }
}
