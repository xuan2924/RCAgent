package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.traces.TraceSpan;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.util.List;

/** Span validation shared by the OTLP consumer; there is no HTTP publication path any more. */
@Service
public class SpanIngestion {
    private final Validator validator;
    public SpanIngestion(Validator validator) { this.validator=validator; }
    public void validate(List<TraceSpan> spans) {
        if (spans==null || spans.isEmpty() || spans.size()>500) throw invalid();
        for (var span:spans)
            if (span==null || !validator.validate(span).isEmpty()) throw invalid();
    }
    private BusinessException invalid() { return new BusinessException("INVALID_SPANS","Span 批次须为 1–500 条，使用非零小写标识、有效起止时间及最长 24 小时耗时",HttpStatus.BAD_REQUEST); }
}
