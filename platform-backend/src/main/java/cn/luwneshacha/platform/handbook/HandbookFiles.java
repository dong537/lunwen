package cn.luwneshacha.platform.handbook;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.CancellationException;

final class HandbookFiles {
  static final long MAX_BYTES=50L*1024*1024;
  static final String DOCX="application/vnd.openxmlformats-officedocument.wordprocessingml.document";
  record Evidence(long size,String sha256) {}
  static final class TooLarge extends IOException {}
  private HandbookFiles() {}
  static Evidence save(InputStream input,Path target,Duration budget) throws IOException {
    long end=System.nanoTime()+budget.toNanos(),size=0;
    MessageDigest hash;
    try {hash=MessageDigest.getInstance("SHA-256");}
    catch(NoSuchAlgorithmException impossible){throw new IllegalStateException("SHA-256 unavailable",impossible);}
    try(var output=Files.newOutputStream(target)) {
      byte[] buffer=new byte[64*1024];
      for(int count;(count=input.read(buffer))!=-1;) {
        if(Thread.currentThread().isInterrupted()) throw new CancellationException("handbook copy interrupted");
        if(System.nanoTime()>=end) throw new IOException("handbook source read deadline exceeded");
        size+=count;if(size>MAX_BYTES) throw new TooLarge();
        output.write(buffer,0,count);hash.update(buffer,0,count);
      }
    }
    return new Evidence(size,HexFormat.of().formatHex(hash.digest()));
  }
  static Evidence evidence(Path source,Duration budget) throws IOException {
    long end=System.nanoTime()+budget.toNanos(),size=0;
    MessageDigest hash;
    try {hash=MessageDigest.getInstance("SHA-256");}
    catch(NoSuchAlgorithmException impossible){throw new IllegalStateException("SHA-256 unavailable",impossible);}
    try(var input=Files.newInputStream(source)) {
      byte[] buffer=new byte[64*1024];
      for(int count;(count=input.read(buffer))!=-1;) {
        if(Thread.currentThread().isInterrupted()) throw new CancellationException("handbook evidence interrupted");
        if(System.nanoTime()>=end) throw new CancellationException("handbook evidence deadline exceeded");
        size+=count;if(size>MAX_BYTES) throw new TooLarge();
        hash.update(buffer,0,count);
      }
    }
    if(size==0) throw new IOException("marked DOCX is empty");
    return new Evidence(size,HexFormat.of().formatHex(hash.digest()));
  }
}
