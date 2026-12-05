package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Log validation shared by the OTLP consumer; there is no HTTP publication path any more. */
@org.springframework.stereotype.Service
public class LogIngestion {
    private final jakarta.validation.Validator validator;
    public LogIngestion(jakarta.validation.Validator validator) { this.validator=validator; }
    public void validate(List<LogEntry> entries) {
        if (entries == null || entries.isEmpty() || entries.size()>500)
            throw new BusinessException("INVALID_BATCH", "每批日志须为 1–500 条", HttpStatus.BAD_REQUEST);
        if (entries.stream().anyMatch(entry -> entry == null || !validator.validate(entry).isEmpty() || !TelemetryTime.supported(entry.timestamp()) || entry.message().getBytes(StandardCharsets.UTF_8).length>16384))
            throw new BusinessException("INVALID_LOG", "日志字段无效：请检查消息大小、标识和 1970–2105 年时间范围", HttpStatus.BAD_REQUEST);
    }
}
