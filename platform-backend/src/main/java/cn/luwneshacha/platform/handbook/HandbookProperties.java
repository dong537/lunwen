package cn.luwneshacha.platform.handbook;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("platform.handbook")
public record HandbookProperties(@DefaultValue("true") boolean enabled,@DefaultValue("PT18M") Duration lease) {
  public HandbookProperties {
    if(lease==null || lease.compareTo(Duration.ofMinutes(17))<=0)
      throw new IllegalArgumentException("platform.handbook.lease must be greater than 17 minutes for source read, inspection, marked DOCX generation and hashing, upload, and state commit budgets");
  }
}
