package io.rcagent.alias;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ServiceAliasRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Size(max = 256) String alias,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Size(max = 64) String sourceSystem,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Pattern(regexp = "[a-zA-Z0-9._:-]{1,128}") String canonicalService,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9._-]{0,63}") String domainId) {
    public ServiceAliasRequest {
        alias = alias == null ? null : alias.strip();
        sourceSystem = sourceSystem == null ? null : sourceSystem.strip();
        canonicalService = canonicalService == null ? null : canonicalService.strip();
        domainId = domainId == null ? null : domainId.strip();
    }

    ServiceAlias toAlias() {
        return new ServiceAlias(alias, sourceSystem, canonicalService, domainId);
    }
}
