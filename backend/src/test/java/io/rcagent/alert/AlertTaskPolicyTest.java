package io.rcagent.alert;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static io.rcagent.alert.AlertTaskPolicy.Action.*;

class AlertTaskPolicyTest {
    @Test void onlyNewScopedCurrentFiringOpensWork() {
        var policy=new AlertTaskPolicy();
        var time=Instant.EPOCH;
        var firing=new AlertLifecycle.Occurrence(AlertLifecycle.Status.FIRING,time,null);
        var resolved=new AlertLifecycle.Occurrence(AlertLifecycle.Status.RESOLVED,time,time);
        var current=AlertLifecycle.advance(null,firing);
        assertThat(policy.decide("svc",current,true,false)).isEqualTo(CREATE);
        assertThat(policy.decide(null,current,true,false)).isEqualTo(NO_SERVICE);
        assertThat(policy.decide("svc",current,false,true)).isEqualTo(DUPLICATE);
        assertThat(policy.decide("svc",current,true,true)).isEqualTo(ANNOTATIONS_ONLY);
        assertThat(policy.decide("svc",AlertLifecycle.advance(firing,resolved),true,false)).isEqualTo(ARCHIVE_ONLY);
        assertThat(policy.decide("svc",AlertLifecycle.advance(resolved,firing),true,false)).isEqualTo(ARCHIVE_ONLY);
        assertThat(policy.decide("svc",AlertLifecycle.advance(new AlertLifecycle.Occurrence(AlertLifecycle.Status.FIRING,time.plusSeconds(10),null),firing),true,false)).isEqualTo(ARCHIVE_ONLY);
    }
}
