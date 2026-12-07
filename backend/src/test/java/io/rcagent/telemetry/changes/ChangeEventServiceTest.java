package io.rcagent.telemetry.changes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChangeEventServiceTest {
    private final jakarta.validation.ValidatorFactory validators = jakarta.validation.Validation.buildDefaultValidatorFactory();
    private final ChangeEventStore store = org.mockito.Mockito.mock(ChangeEventStore.class);
    private final ChangeEventService service = new ChangeEventService(store, validators.getValidator(), new ObjectMapper());
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    @AfterEach void close() { validators.close(); }

    @Test void omittedIdIsGeneratedOnceAndTheEventIsStored() {
        when(store.insert(any())).thenReturn(true);
        UUID id = service.record(request(null, ChangeType.DEPLOY, START));
        var captured = ArgumentCaptor.forClass(ChangeEvent.class);
        verify(store).insert(captured.capture());
        assertThat(id).isEqualTo(captured.getValue().id());
        assertThat(captured.getValue().service()).isEqualTo("orders");
        assertThat(captured.getValue().metadata()).containsEntry("revision", 7);
    }

    @Test void suppliedIdKeepsWebhookRetriesIdempotent() {
        UUID id = UUID.randomUUID();
        when(store.insert(any())).thenReturn(false);
        assertThat(service.record(request(id, ChangeType.K8S_EVENT, START))).isEqualTo(id);
    }

    @Test void eventTimeMustBeInTheSupportedRange() {
        assertThatThrownBy(() -> service.record(request(null, ChangeType.CONFIG, Instant.parse("1969-12-31T23:59:59Z"))))
                .isInstanceOf(BusinessException.class);
    }

    @Test void oversizedMetadataIsRejectedBeforeStorage() {
        var request = new ChangeEventRequest(null, "orders", "prod", ChangeType.CONFIG, "config", "",
                null, null, "ops", "mock", START, Map.of("blob", "x".repeat(70 * 1024)));
        assertThatThrownBy(() -> service.record(request)).isInstanceOf(BusinessException.class);
    }

    @Test void queryReturnsBoundedPagesWithCursorSemantics() {
        var event = new ChangeEvent(UUID.randomUUID(), "orders", "prod", ChangeType.DEPLOY, "deploy", "",
                "1.0", "1.1", "ci", "mock", START, Map.of());
        when(store.query(eq("orders"), eq(START), any(), any(), anyInt(), anyInt())).thenReturn(List.of(event, event));
        var page = service.query("orders", START, START.plusSeconds(3600), ChangeType.DEPLOY, 1, 0);
        assertThat(page.events()).containsExactly(event);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextOffset()).isEqualTo(1);
        assertThat(page.state()).isEqualTo("READY");
    }

    @Test void invalidWindowsAndPagesAreRejectedBeforeStorage() {
        assertThatThrownBy(() -> service.query("orders", START, START, null, 10, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.query("orders", START, START.plusSeconds(1), null, 0, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.query("bad service", START, START.plusSeconds(1), null, 10, 0)).isInstanceOf(BusinessException.class);
    }

    private static ChangeEventRequest request(UUID id, ChangeType type, Instant occurredAt) {
        return new ChangeEventRequest(id, "orders", "prod", type, "deploy orders", "rolled out", "1.0", "1.1",
                "ci", "mock", occurredAt, Map.of("revision", 7));
    }
}
