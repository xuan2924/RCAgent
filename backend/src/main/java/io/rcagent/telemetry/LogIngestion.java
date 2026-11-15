package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.util.List;

@org.springframework.stereotype.Service
public class LogIngestion {
    public record Accepted(int accepted, String state) {}
    private final LogPublisher publisher;
    private final jakarta.validation.Validator validator;
    public LogIngestion(LogPublisher publisher, jakarta.validation.Validator validator) { this.publisher=publisher; this.validator=validator; }
    public Accepted accept(List<LogEntry> entries) {
        validate(entries);
        publisher.publish(List.copyOf(entries));
        return new Accepted(entries.size(), "KAFKA_ACCEPTED");
    }
    public void validate(List<LogEntry> entries) {
        if (entries == null || entries.isEmpty() || entries.size()>500)
            throw new BusinessException("INVALID_BATCH", "每批日志须为 1–500 条", HttpStatus.BAD_REQUEST);
        if (entries.stream().anyMatch(entry -> entry == null || !validator.validate(entry).isEmpty() || !TelemetryTime.supported(entry.timestamp()) || entry.message().getBytes(StandardCharsets.UTF_8).length>16384))
            throw new BusinessException("INVALID_LOG", "日志字段无效：请检查消息大小、标识和 1900–2299 年时间范围", HttpStatus.BAD_REQUEST);
    }
}
