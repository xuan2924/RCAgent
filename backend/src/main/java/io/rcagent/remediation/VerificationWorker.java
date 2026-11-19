package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
@EnableConfigurationProperties(VerificationProperties.class)
public class VerificationWorker {
    private static final Logger log = LoggerFactory.getLogger(VerificationWorker.class);
    private final VerificationMapper mapper;
    private final RecoveryObservation observations;
    private final VerificationProperties properties;
    private final ObjectMapper json;
    private UUID registrationCursor;

    public VerificationWorker(
            VerificationMapper mapper,
            RecoveryObservation observations,
            VerificationProperties properties,
            ObjectMapper json) {
        this.mapper = mapper;
        this.observations = observations;
        this.properties = properties;
        this.json = json;
    }

    @Scheduled(
            fixedDelayString = "${rcagent.verification.poll-millis:5000}",
            scheduler = "verificationScheduler")
    public void tick() {
        try {
            register();
            mapper.expire();
            UUID token = UUID.randomUUID();
            for (var row : mapper.claim(token)) {
                evaluate(row, token);
            }
        } catch (Exception failure) {
            log.warn("Simulated verification deferred ({})", failure.getClass().getSimpleName());
        }
    }

    /** Re-reads the original observation window; never has access to MockControl. */
    public void recheck(UUID task, UUID action) {
        UUID token = UUID.randomUUID();
        var row =
                mapper.claimRecheck(task, action, token)
                        .orElseThrow(() -> RemediationService.error("VERIFICATION_NOT_READY"));
        evaluate(row, token);
    }

    private void evaluate(VerificationMapper.Row row, UUID token) {
        RecoveryObservation.Result result;
        try {
            var criteria = json.readValue(row.criteria(), VerificationProperties.class);
            result =
                    observations.evaluate(
                            new RecoveryObservation.Scope(
                                    row.sourceEpoch(),
                                    row.revision(),
                                    row.windowStart(),
                                    row.windowEnd(),
                                    criteria));
        } catch (Exception failure) {
            String code =
                    failure instanceof JsonProcessingException
                            ? "CONFIGURATION_INVALID"
                            : "QUERY_FAILED";
            log.warn("Simulated verification {} failed ({})", row.actionId(), code);
            result = new RecoveryObservation.Result("INSUFFICIENT_DATA", code, Map.of());
        }
        try {
            // Existing JSON storage now carries both scalar observations and condition details.
            var payload = new LinkedHashMap<String, Object>(result.values());
            payload.put("criteria", result.criteria());
            if (mapper.finish(
                            row.actionId(),
                            token,
                            result.verdict(),
                            result.reason(),
                            json.writeValueAsString(payload))
                    != 1) {
                throw RemediationService.error("VERIFICATION_LEASE_LOST");
            }
        } catch (JsonProcessingException invalid) {
            throw RemediationService.error("VERIFICATION_SERIALIZATION_FAILED");
        }
    }

    private void register() throws JsonProcessingException {
        var candidates = mapper.unregistered(registrationCursor);
        if (candidates.isEmpty()) {
            registrationCursor = null;
            return;
        }
        var registered =
                mapper.registered(candidates.stream().map(RemediationMapper.Row::id).toList());
        for (var row : candidates) {
            if (registered.contains(row.id())) {
                continue;
            }
            var receipt = json.readValue(row.receipt(), MockControl.Receipt.class);
            if (receipt == null
                    || !receipt.matches(
                            row.id(), row.sourceEpoch(), row.expectedRevision(), row.action())) {
                log.warn("Invalid stored simulated receipt for {}", row.id());
                continue;
            }
            Instant start =
                    receipt.appliedState().changedAt().plusSeconds(properties.settleSeconds());
            Instant rounded = start.truncatedTo(ChronoUnit.MILLIS);
            if (!rounded.equals(start)) {
                rounded = rounded.plusMillis(1);
            }
            Instant end = rounded.plusSeconds(properties.observationSeconds());
            mapper.insert(
                    row.id(),
                    row.taskId(),
                    row.sourceEpoch(),
                    row.expectedRevision() + 1,
                    rounded,
                    end,
                    end.plusSeconds(properties.ingestionGraceSeconds()),
                    json.writeValueAsString(properties));
        }
        registrationCursor = candidates.getLast().id();
    }
}
