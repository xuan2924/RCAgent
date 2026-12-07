package io.rcagent.telemetry.logs;

import io.rcagent.alias.ServiceAliasService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Log page plus how the requested service name was resolved to a canonical service. */
public record LogsResolvedView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LogView> rows,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasMore,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer nextOffset,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) ServiceAliasService.Resolution resolution) {
    static LogsResolvedView of(LogQueries.Page page, ServiceAliasService.Resolution resolution, LogPayloadParser parser) {
        var rows = page.rows().stream().map(entry -> LogView.of(entry, parser)).toList();
        return new LogsResolvedView(rows, page.hasMore(), page.nextOffset(), page.state(), resolution);
    }
}
