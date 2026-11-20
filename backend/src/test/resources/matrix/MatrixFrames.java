package io.rcagent.mock;
import java.time.*;
import java.util.*;

/** Compiled with the standalone Mock producer, never included in production. */
public final class MatrixFrames {
    public static List<byte[]> wrongAction(UUID epoch, Instant start) {
        var control=new ScenarioControl(Clock.fixed(start,ZoneOffset.UTC),epoch);
        control.change(new ScenarioControl.Change(UUID.randomUUID(),epoch,0L,ScenarioControl.Phase.POOL_TIMEOUT));
        var receipt=control.remediate(new ScenarioControl.Remediation(UUID.randomUUID(),epoch,1L,ScenarioControl.RemediationAction.ISOLATE_SLOW_DOWNSTREAM));
        var state=receipt.appliedState();
        if(state.revision()!=2 || !receipt.changed() || receipt.replayed() || state.phase()!=ScenarioControl.Phase.POOL_TIMEOUT) throw new AssertionError("wrong action must apply once without resolving the pool fault");
        var clock=new Clock(){long i;public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return start.plusSeconds(i*10);}};
        var generator=new ScenarioGenerator(clock,UUID::randomUUID,state);var frames=new ArrayList<byte[]>();
        for(clock.i=0;clock.i<6;clock.i++) frames.add(generator.next(state).metrics().toByteArray());return frames;
    }
}
