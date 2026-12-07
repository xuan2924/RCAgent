package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.util.List;

@Service
public class MetricIngestion {
    private final Validator validator;
    public MetricIngestion(Validator validator) { this.validator=validator; }
    static boolean safeLabels(java.util.Map<String,String> labels) {
        return labels.size()<=32 && labels.entrySet().stream().allMatch(e -> e.getKey().length()<=128
                && e.getValue().length()<=512 && !java.util.Set.of("trace_id","span_id","request_id","user_id")
                .contains(e.getKey().toLowerCase(java.util.Locale.ROOT).replace('.', '_')));
    }
    public void validate(List<MetricSample> samples) {
        if (samples==null || samples.isEmpty() || samples.size()>500)
            throw new BusinessException("INVALID_BATCH","每批指标须为 1–500 条",HttpStatus.BAD_REQUEST);
        if (samples.stream().anyMatch(s -> s==null || !validator.validate(s).isEmpty() || !TelemetryTime.supported(s.timestamp())
                || !safeLabels(s.labels()) || !Double.isFinite(s.value()) || (s.kind()==MetricKind.COUNTER && s.value()<0)))
            throw new BusinessException("INVALID_METRIC","指标须有合法时间、有限数值、单位和标签；累计计数不能为负",HttpStatus.BAD_REQUEST);
    }
}
