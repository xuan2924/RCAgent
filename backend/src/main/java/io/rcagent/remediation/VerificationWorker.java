package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.slf4j.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(VerificationProperties.class)
public class VerificationWorker {
    private static final Logger log=LoggerFactory.getLogger(VerificationWorker.class);
    private final VerificationMapper mapper;
    private final RecoveryObservation observations;
    private final VerificationProperties properties;
    private final ObjectMapper json;
    public VerificationWorker(VerificationMapper mapper,RecoveryObservation observations,VerificationProperties properties,ObjectMapper json) {
        this.mapper=mapper; this.observations=observations; this.properties=properties; this.json=json;
    }
    @Scheduled(fixedDelayString="${rcagent.verification.poll-millis:5000}", scheduler="verificationScheduler")
    public void tick() {
        try {
            register();
            mapper.expire();
            UUID token=UUID.randomUUID();
            var claimed=mapper.claim(token);
            if (claimed.isEmpty()) return;
            var row=claimed.getFirst();
            RecoveryObservation.Result result;
            try {
                var criteria=json.readValue(row.criteria(),VerificationProperties.class);
                result=observations.evaluate(new RecoveryObservation.Scope(row.sourceEpoch(),row.revision(),row.windowStart(),row.windowEnd(),criteria));
            } catch (Exception failure) {
                String code=failure instanceof JsonProcessingException?"CONFIGURATION_INVALID":
                    failure instanceof io.rcagent.common.BusinessException business && business.code().matches("[A-Z0-9_]{1,64}")
                        ? business.code():"QUERY_FAILED";
                log.warn("Simulated verification {} failed ({})",row.actionId(),code);
                result=new RecoveryObservation.Result("INSUFFICIENT_DATA",code,Map.of());
            }
            mapper.finish(row.actionId(),token,result.verdict(),result.reason(),json.writeValueAsString(result.values()));
        } catch (Exception failure) {
            // No source control calls and no action replay; an expired check becomes visibly insufficient.
            log.warn("Simulated verification deferred ({})",failure.getClass().getSimpleName());
        }
    }
    private void register() throws JsonProcessingException {
        var pending=mapper.unregistered();
        if (pending.isEmpty()) return;
        var row=pending.getFirst();
        var receipt=json.readValue(row.receipt(),MockControl.Receipt.class);
        if (receipt==null || !receipt.matches(row.id(),row.sourceEpoch(),row.expectedRevision())) {
            log.warn("Invalid stored simulated receipt for {}",row.id());
            return;
        }
        Instant start=receipt.appliedState().changedAt().plusSeconds(properties.settleSeconds());
        Instant rounded=start.truncatedTo(ChronoUnit.MILLIS);
        if (!rounded.equals(start)) rounded=rounded.plusMillis(1);
        Instant end=rounded.plusSeconds(properties.observationSeconds());
        mapper.insert(row.id(),row.taskId(),row.sourceEpoch(),row.expectedRevision()+1,rounded,end,
            end.plusSeconds(properties.ingestionGraceSeconds()),json.writeValueAsString(properties));
    }
}
