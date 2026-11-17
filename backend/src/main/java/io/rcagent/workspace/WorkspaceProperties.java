package io.rcagent.workspace;

import jakarta.validation.constraints.NotBlank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("rcagent.workspace")
public record WorkspaceProperties(
        boolean enabled, @NotBlank String daemon, @NotBlank String image) {}
