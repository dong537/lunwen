package cn.luwneshacha.platform.handbook;

/** Durable evidence for the exact marked DOCX produced by a worker attempt. */
public record HandbookMarkedArtifact(int attempt,long size,String sha256) {
  public HandbookMarkedArtifact {
    if(attempt<1 || attempt>HandbookInspection.MAX_ATTEMPTS || size<=0 || size>HandbookFiles.MAX_BYTES
        || sha256==null || !sha256.matches("[0-9a-f]{64}"))
      throw new IllegalArgumentException("invalid marked artifact evidence");
  }
}
