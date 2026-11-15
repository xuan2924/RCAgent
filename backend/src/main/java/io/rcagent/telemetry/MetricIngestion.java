package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.util.List;

@Service
public class MetricIngestion {
    private final MetricPublisher publisher;
    private final Validator validator;
    public MetricIngestion(MetricPublisher publisher,Validator validator) { this.publisher=publisher; this.validator=validator; }
    public IngestionReceipt accept(List<MetricSample> samples) {
        validate(samples); publisher.publish(List.copyOf(samples)); return IngestionReceipt.kafka(samples.size());
    }
    public void validate(List<MetricSample> samples) {
        if (samples==null || samples.isEmpty() || samples.size()>500)
            throw new BusinessException("INVALID_BATCH","每批指标须为 1–500 条",HttpStatus.BAD_REQUEST);
        if (samples.stream().anyMatch(s -> s==null || !validator.validate(s).isEmpty() || !TelemetryTime.supported(s.timestamp())
                || !Double.isFinite(s.value()) || (s.kind()==MetricKind.COUNTER && s.value()<0)))
            throw new BusinessException("INVALID_METRIC","指标须有合法时间、有限数值、单位和标签；累计计数不能为负",HttpStatus.BAD_REQUEST);
    }
}
