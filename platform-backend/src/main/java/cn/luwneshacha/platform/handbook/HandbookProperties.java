package cn.luwneshacha.platform.handbook;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("platform.handbook")
public record HandbookProperties(@DefaultValue("true") boolean enabled,@DefaultValue("PT10M") Duration lease) {
  public HandbookProperties {
    if(lease==null || lease.compareTo(Duration.ofMinutes(8))<=0)
      throw new IllegalArgumentException("platform.handbook.lease 必须大于8分钟的存储、解析与状态提交预算");
  }
}
