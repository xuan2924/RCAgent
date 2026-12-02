package io.rcagent.telemetry;

import io.rcagent.alias.ServiceAliasService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Log page plus how the requested service name was resolved to a canonical service. */
public record LogsResolvedView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LogEntry> rows,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasMore,
        Integer nextOffset,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ServiceAliasService.Resolution resolution) {
    static LogsResolvedView of(LogQueries.Page page, ServiceAliasService.Resolution resolution) {
        return new LogsResolvedView(page.rows(), page.hasMore(), page.nextOffset(), page.state(), resolution);
    }
}
