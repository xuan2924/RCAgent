package io.rcagent.telemetry.changes;

import io.rcagent.alias.ServiceAliasService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(name = "ChangeEventsView")
public record ChangeEventsView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ChangeEvent> events,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasMore,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer nextOffset,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) ServiceAliasService.Resolution resolution) {
    static ChangeEventsView of(ChangeEventService.Page page, ServiceAliasService.Resolution resolution) {
        return new ChangeEventsView(page.events(), page.hasMore(), page.nextOffset(), page.state(), resolution);
    }
}
