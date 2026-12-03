package io.rcagent.mock;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class ScenarioControlTest {
    private final UUID epoch=UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final Clock clock=Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"),ZoneOffset.UTC);
    private final ScenarioControl control=new ScenarioControl(clock,epoch);
    @Test void stageAcknowledgementIsNotAnObservationOfRecovery() {
        assertThat(control.snapshot().phase()).isEqualTo(ScenarioControl.Phase.NORMAL);
        var command=command(0,ScenarioControl.Phase.POOL_TIMEOUT);
        var applied=control.change(command);
        assertThat(applied.changed()).isTrue(); assertThat(applied.replayed()).isFalse();
        assertThat(applied.appliedState().revision()).isEqualTo(1);
        var replay=control.change(command);
        assertThat(replay.replayed()).isTrue(); assertThat(replay.appliedState()).isEqualTo(applied.appliedState());
        assertThat(control.snapshot().revision()).isEqualTo(1);
    }
    @Test void staleRevisionAndReusedActionIdsCannotChangeTheStage() {
        var first=command(0,ScenarioControl.Phase.POOL_TIMEOUT); control.change(first);
        assertThatThrownBy(() -> control.change(command(0,ScenarioControl.Phase.NORMAL))).isInstanceOf(ScenarioControl.Conflict.class);
        assertThatThrownBy(() -> control.change(new ScenarioControl.Change(first.requestId(),epoch,1L,ScenarioControl.Phase.NORMAL))).isInstanceOf(ScenarioControl.Conflict.class);
        assertThat(control.snapshot().phase()).isEqualTo(ScenarioControl.Phase.POOL_TIMEOUT);
    }
    @Test void replayReportsOriginalAcknowledgementWithoutOverwritingNewerState() {
        var first=command(0,ScenarioControl.Phase.POOL_TIMEOUT); control.change(first);
        control.change(command(1,ScenarioControl.Phase.NORMAL));
        var replay=control.change(first);
        assertThat(replay.appliedState().phase()).isEqualTo(ScenarioControl.Phase.POOL_TIMEOUT);
        assertThat(replay.currentState().phase()).isEqualTo(ScenarioControl.Phase.NORMAL);
        assertThat(control.snapshot().revision()).isEqualTo(2);
    }
    @Test void oldActionsCannotCrossASourceRestart() {
        var old=command(0,ScenarioControl.Phase.POOL_TIMEOUT);
        var restarted=new ScenarioControl(clock,UUID.randomUUID());
        assertThatThrownBy(() -> restarted.change(old)).isInstanceOf(ScenarioControl.Conflict.class);
        assertThat(restarted.snapshot().phase()).isEqualTo(ScenarioControl.Phase.NORMAL);
    }
    @Test void evictedIdempotencyEntriesStillFailClosedThroughRevisionFencing() {
        var old=command(0,ScenarioControl.Phase.POOL_TIMEOUT); control.change(old);
        for (int i=0;i<129;i++) {
            var current=control.snapshot();
            control.change(command(current.revision(),current.phase()==ScenarioControl.Phase.NORMAL?ScenarioControl.Phase.POOL_TIMEOUT:ScenarioControl.Phase.NORMAL));
        }
        long revision=control.snapshot().revision();
        assertThatThrownBy(() -> control.change(old)).isInstanceOf(ScenarioControl.Conflict.class);
        assertThat(control.snapshot().revision()).isEqualTo(revision);
    }
    @Test void targetedRemediationResolvesOnlyMatchingFaultWhileWrongActionLeavesFaultActive() {
        control.change(command(0,ScenarioControl.Phase.DOWNSTREAM_SLOW_CASCADE));
        var wrong=new ScenarioControl.ActionCommand(UUID.randomUUID(),ScenarioControl.RemediationAction.EXPAND_DB_POOL,"a".repeat(64),"mock-orders",java.util.Map.of());
        var wrongReceipt=control.applyAction(wrong);
        assertThat(wrongReceipt.changed()).isTrue();
        assertThat(wrongReceipt.revision()).isEqualTo(2);
        // Control plane applied the action, but the underlying downstream fault persists for independent verification to catch.
        assertThat(wrongReceipt.phase()).isEqualTo(ScenarioControl.Phase.DOWNSTREAM_SLOW_CASCADE);
        var replayedWrong=control.applyAction(wrong);
        assertThat(replayedWrong.replayed()).isTrue();
        assertThat(control.snapshot().revision()).isEqualTo(2);

        var right=new ScenarioControl.ActionCommand(UUID.randomUUID(),ScenarioControl.RemediationAction.ISOLATE_SLOW_DOWNSTREAM,"a".repeat(64),"mock-orders",java.util.Map.of());
        var rightReceipt=control.applyAction(right);
        assertThat(rightReceipt.revision()).isEqualTo(3);
        assertThat(rightReceipt.phase()).isEqualTo(ScenarioControl.Phase.NORMAL);
    }
    @Test void actionWebhookAppliesAtCurrentRevisionAndReplaysByIdempotencyKey() {
        control.change(command(0,ScenarioControl.Phase.POOL_TIMEOUT));
        var requestId=UUID.randomUUID();
        var command=new ScenarioControl.ActionCommand(requestId,ScenarioControl.RemediationAction.EXPAND_DB_POOL,"a".repeat(64),"mock-orders",java.util.Map.of("service","mock-orders"));
        var applied=control.applyAction(command);
        assertThat(applied.requestId()).isEqualTo(requestId);
        assertThat(applied.status()).isEqualTo("APPLIED");
        assertThat(applied.phase()).isEqualTo(ScenarioControl.Phase.NORMAL);
        assertThat(applied.revision()).isEqualTo(2);
        assertThat(applied.changed()).isTrue();
        assertThat(applied.replayed()).isFalse();
        var replay=control.applyAction(command);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.revision()).isEqualTo(2);
        assertThat(control.snapshot().revision()).isEqualTo(2);
    }
    @Test void actionWebhookRejectsIdReuseAndAnAlreadyNormalSource() {
        control.change(command(0,ScenarioControl.Phase.POOL_TIMEOUT));
        var requestId=UUID.randomUUID();
        control.applyAction(new ScenarioControl.ActionCommand(requestId,ScenarioControl.RemediationAction.EXPAND_DB_POOL,"a".repeat(64),"mock-orders",java.util.Map.of()));
        assertThatThrownBy(() -> control.applyAction(new ScenarioControl.ActionCommand(requestId,ScenarioControl.RemediationAction.RESTORE_MOCK_OUTPUT,"a".repeat(64),"mock-orders",java.util.Map.of())))
                .isInstanceOfSatisfying(ScenarioControl.Conflict.class, conflict -> assertThat(conflict.code()).isEqualTo("ACTION_ID_REUSED"));
        assertThatThrownBy(() -> control.applyAction(new ScenarioControl.ActionCommand(UUID.randomUUID(),ScenarioControl.RemediationAction.EXPAND_DB_POOL,"a".repeat(64),"mock-orders",java.util.Map.of())))
                .isInstanceOfSatisfying(ScenarioControl.Conflict.class, conflict -> assertThat(conflict.code()).isEqualTo("ALREADY_NORMAL"));
    }
    private ScenarioControl.Change command(long revision,ScenarioControl.Phase phase) {
        return new ScenarioControl.Change(UUID.randomUUID(),epoch,revision,phase);
    }
}
