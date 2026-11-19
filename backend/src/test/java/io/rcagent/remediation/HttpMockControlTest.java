package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

class HttpMockControlTest {
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void disabledAndUnsafeEndpointsNeverCreateAClient() {
        for (String url :
                new String[] {
                    "",
                    "file:///etc/",
                    "http://user:pass@localhost/",
                    "http://localhost/?token=x",
                    "http://localhost/other"
                }) {
            var control =
                    new HttpMockControl(
                            new RemediationProperties(url, "x".repeat(32)),
                            json,
                            () -> {
                                throw new AssertionError("no client");
                            });
            assertThat(control.configured()).isFalse();
            assertThat(control.restore(UUID.randomUUID(), UUID.randomUUID(), 1).state())
                    .isEqualTo("REJECTED");
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void nullSnapshotIsARecognizableUnavailableFailure() {
        var client = mock(HttpClient.class);
        HttpResponse<byte[]> reply = mock(HttpResponse.class);
        when(reply.statusCode()).thenReturn(200);
        when(reply.body()).thenReturn("null".getBytes(StandardCharsets.UTF_8));
        doReturn(CompletableFuture.completedFuture(reply))
                .when(client)
                .sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        var control =
                new HttpMockControl(
                        new RemediationProperties("http://mock-source:8091/", "x".repeat(32)),
                        json,
                        () -> client);
        assertThatThrownBy(control::snapshot)
                .isInstanceOf(io.rcagent.common.BusinessException.class)
                .extracting("code")
                .isEqualTo("MOCK_CONTROL_UNAVAILABLE");
    }

    @SuppressWarnings("unchecked")
    @Test
    void onlyFixedNormalPhaseEndpointIsCalledAndReplyIdentityIsChecked() throws Exception {
        var client = mock(HttpClient.class);
        HttpResponse<byte[]> reply = mock(HttpResponse.class);
        UUID id = UUID.randomUUID(), epoch = UUID.randomUUID();
        var applied = new MockControl.State(epoch, 2, MockControl.Phase.NORMAL, Instant.EPOCH);
        when(reply.statusCode()).thenReturn(200);
        when(reply.body())
                .thenReturn(
                        json.writeValueAsBytes(
                                new MockControl.Receipt(id, applied, applied, true, false)));
        doReturn(CompletableFuture.completedFuture(reply))
                .when(client)
                .sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        var control =
                new HttpMockControl(
                        new RemediationProperties("http://mock-source:8091/", "x".repeat(32)),
                        json,
                        () -> client);
        assertThat(control.restore(id, epoch, 1).state()).isEqualTo("APPLIED");
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).sendAsync(request.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(request.getValue().uri().toString())
                .isEqualTo("http://mock-source:8091/api/mock/phase");
        assertThat(request.getValue().bodyPublisher().orElseThrow().contentLength())
                .isBetween(1L, 4096L);
        assertThat(request.getValue().timeout()).contains(java.time.Duration.ofSeconds(5));
        when(reply.body()).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
        assertThat(control.restore(id, epoch, 1).state()).isEqualTo("UNCERTAIN");
        when(reply.statusCode()).thenReturn(409);
        assertThat(control.restore(id, epoch, 1).state()).isEqualTo("REJECTED");
        when(reply.statusCode()).thenReturn(500);
        assertThat(control.restore(id, epoch, 1).state()).isEqualTo("UNCERTAIN");

        // Targeted remediation posts to /api/mock/remediate and accepts non-NORMAL applied receipt.
        var stillFaulting =
                new MockControl.State(
                        epoch, 2, MockControl.Phase.DOWNSTREAM_SLOW_CASCADE, Instant.EPOCH);
        when(reply.statusCode()).thenReturn(200);
        when(reply.body())
                .thenReturn(
                        json.writeValueAsBytes(
                                new MockControl.Receipt(
                                        id, stillFaulting, stillFaulting, true, false)));
        assertThat(control.execute(id, epoch, 1, "EXPAND_DB_POOL").state()).isEqualTo("APPLIED");
        var targeted = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, atLeastOnce()).sendAsync(targeted.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(targeted.getValue().uri().toString())
                .isEqualTo("http://mock-source:8091/api/mock/remediate");
        assertThat(control.execute(id, epoch, 1, "ARBITRARY_SHELL").state()).isEqualTo("REJECTED");
    }
}
