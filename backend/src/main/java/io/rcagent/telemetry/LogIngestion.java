package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class LogIngestion {
    public record Accepted(int accepted, String state) {}
    private final LogPublisher publisher;
    public LogIngestion(LogPublisher publisher) { this.publisher=publisher; }
    public Accepted accept(List<LogEntry> entries) {
        if (entries == null || entries.isEmpty() || entries.size()>500)
            throw new BusinessException("INVALID_BATCH", "每批日志须为 1–500 条", HttpStatus.BAD_REQUEST);
        if (entries.stream().anyMatch(entry -> entry == null || entry.message() == null || entry.message().getBytes(StandardCharsets.UTF_8).length>16384))
            throw new BusinessException("INVALID_LOG", "日志消息不能为空且最多 16 KiB", HttpStatus.BAD_REQUEST);
        publisher.publish(List.copyOf(entries));
        return new Accepted(entries.size(), "KAFKA_ACCEPTED");
    }
}
