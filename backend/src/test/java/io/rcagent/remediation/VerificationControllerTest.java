package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.task.TaskService;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class VerificationControllerTest {
    @Test
    void returnsStoredConditionsAlongsideLegacyObservations() throws Exception {
        var mapper = mock(VerificationMapper.class);
        var tasks = mock(TaskService.class);
        var worker = mock(VerificationWorker.class);
        var json = new ObjectMapper().findAndRegisterModules();
        var task = UUID.randomUUID();
        var action = UUID.randomUUID();
        var criterion =
                new CriterionResult(
                        "pool.peakPending",
                        "mock-orders",
                        "db.client.connection.pending_requests",
                        0d,
                        1d,
                        6,
                        "PASS",
                        "WITHIN_LIMIT");
        var payload =
                json.writeValueAsString(
                        Map.of("pool.peakPending", 0d, "criteria", List.of(criterion)));
        when(mapper.list(task))
                .thenReturn(
                        List.of(
                                new VerificationMapper.Row(
                                        action,
                                        task,
                                        UUID.randomUUID(),
                                        2,
                                        Instant.EPOCH,
                                        Instant.EPOCH.plusSeconds(60),
                                        Instant.EPOCH.plusSeconds(80),
                                        "{}",
                                        "COMPLETE",
                                        "INSUFFICIENT_DATA",
                                        "MISSING_OR_AMBIGUOUS_SERIES",
                                        payload,
                                        Instant.EPOCH)));
        var service = new VerificationService(mapper, json);
        var controller = new VerificationController(service, tasks, worker);
        var view = controller.recheck(task, action).getFirst();
        assertThat(view.criterionResults()).containsExactly(criterion);
        assertThat(view.observations()).isEqualTo(payload);
        verify(worker).recheck(task, action);
        var order = inOrder(tasks, worker);
        order.verify(tasks).get(task);
        order.verify(worker).recheck(task, action);
    }
}
