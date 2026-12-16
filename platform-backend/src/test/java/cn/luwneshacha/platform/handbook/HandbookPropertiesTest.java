package cn.luwneshacha.platform.handbook;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.junit.jupiter.api.Test;

class HandbookPropertiesTest {
  @Test void defaultsToEighteenMinuteLease() {
    var binder=new Binder(new MapConfigurationPropertySource(Map.of("platform.handbook.enabled", "true")));
    var properties=binder.bind("platform.handbook",Bindable.of(HandbookProperties.class)).get();
    assertEquals(Duration.ofMinutes(18),properties.lease());
  }

  @Test void rejectsLeaseAtOrBelowSeventeenMinutes() {
    assertThrows(IllegalArgumentException.class,
        ()->new HandbookProperties(true,Duration.ofMinutes(17)));
    assertThrows(IllegalArgumentException.class,
        ()->new HandbookProperties(true,Duration.ofMinutes(16)));
  }

  @Test void acceptsLeaseAboveSeventeenMinutes() {
    assertEquals(Duration.ofMinutes(17).plusNanos(1),
        new HandbookProperties(true,Duration.ofMinutes(17).plusNanos(1)).lease());
  }

  @Test void rejectsNullLease() {
    assertThrows(IllegalArgumentException.class,()->new HandbookProperties(true,null));
  }
}
