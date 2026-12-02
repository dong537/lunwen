package cn.luwneshacha.platform.handbook;

public final class HandbookDocumentException extends RuntimeException {
  public HandbookDocumentException(String message) { super(message); }
  public HandbookDocumentException(String message,Exception cause) { super(message,cause); }
}
