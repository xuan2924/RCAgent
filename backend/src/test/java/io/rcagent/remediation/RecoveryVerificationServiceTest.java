package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

class RecoveryVerificationServiceTest {
    final UUID task = UUID.randomUUID();
    final UUID request = UUID.randomUUID();
    final UUID run = UUID.randomUUID();
    final RemediationRequestStore requests = mock(RemediationRequestStore.class);
    final RecoveryVerificationStore store = mock(RecoveryVerificationStore.class);
    final RecoveryVerificationService service =
            new RecoveryVerificationService(requests, store, new ObjectMapper());

    @Test
    void everyVersionIsReturnedInOrderWithItsDecodedObservations() {
        when(requests.find(task, request))
                .thenReturn(Optional.of(requestRow(request)));
        when(store.history(task, request))
                .thenReturn(
                        List.of(
                                row(1, "SIMULATED_RECOVERED", "{\"round\":1}", true),
                                row(2, "NOT_RECOVERED", "{\"round\":2}", true)));

        var history = service.list(task, request);

        assertThat(history).extracting(RecoveryVerificationView::version).containsExactly(1, 2);
        assertThat(history).extracting(RecoveryVerificationView::verdict)
                .containsExactly("SIMULATED_RECOVERED", "NOT_RECOVERED");
        assertThat(history.get(1).observations().path("round").asInt()).isEqualTo(2);
        assertThat(history).extracting(RecoveryVerificationView::terminal)
                .as("terminal information is carried to the client for polling")
                .containsExactly(true, true);
    }

    @Test
    void oneUnreadableObservationDoesNotHideTheRestOfTheHistory() {
        when(requests.find(task, request))
                .thenReturn(Optional.of(requestRow(request)));
        when(store.history(task, request))
                .thenReturn(
                        List.of(
                                row(1, "INSUFFICIENT_DATA", "not-json", false),
                                row(2, "SIMULATED_RECOVERED", "{\"round\":2}", true)));

        var history = service.list(task, request);

        assertThat(history).hasSize(2);
        assertThat(history.get(0).observations().path("failure").asText())
                .isEqualTo("UNREADABLE_OBSERVATIONS");
        assertThat(history.get(1).observations().path("round").asInt()).isEqualTo(2);
    }

    @Test
    void historyForAnUnknownRequestIsNotFound() {
        when(requests.find(task, request)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.list(task, request))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REMEDIATION_REQUEST_NOT_FOUND");
    }

    private RecoveryVerificationMapper.Row row(
            int version, String verdict, String observations, boolean terminal) {
        return new RecoveryVerificationMapper.Row(
                request,
                version,
                task,
                "baseline-health-v1",
                Instant.parse("2026-01-01T00:09:00Z"),
                Instant.parse("2026-01-01T00:10:00Z"),
                verdict,
                "reason",
                observations,
                Instant.parse("2026-01-01T00:10:01Z"),
                terminal);
    }

    private RemediationRequestMapper.Row requestRow(UUID id) {
        return new RemediationRequestMapper.Row(
                id,
                task,
                run,
                "EXPAND_DB_POOL",
                "{\"service\":\"orders\"}",
                "a".repeat(64),
                "DISPATCHED",
                3,
                "operator",
                Instant.EPOCH,
                "approver",
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(600),
                Instant.EPOCH,
                "{\"status\":\"APPLIED\"}",
                null);
    }
}
