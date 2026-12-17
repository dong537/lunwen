package cn.luwneshacha.thesis.document;

import java.util.Objects;

/** Nonblank bibliography text the parser could not associate with a reference entry. */
public record UnparsedReference(String text, SourceAddress source, String reasonCode) {
  public UnparsedReference {
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(reasonCode, "reasonCode");
  }
}
