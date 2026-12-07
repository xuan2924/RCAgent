package io.rcagent.task;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;

/** Read and publish the versioned scheduling truth that every claimed task pins. */
@RestController
@RequestMapping("/api/admin/runtime-config")
public class RuntimeConfigController {
    private final RuntimeConfigStore configs;

    public RuntimeConfigController(RuntimeConfigStore configs) {
        this.configs = configs;
    }

    @Schema(name = "RuntimeConfigRequest")
    public record PublishRequest(
            @Min(30) int leaseSeconds,
            @Min(60) @Max(600) int timeoutSeconds,
            @Min(1) @Max(10) int maxAttempts) {
        RuntimeParameters toParameters() {
            return new RuntimeParameters(leaseSeconds, timeoutSeconds, maxAttempts);
        }
    }

    @GetMapping
    public RuntimeConfigVersion current() {
        return configs.current();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RuntimeConfigVersion publish(@Valid @RequestBody PublishRequest request, Principal principal) {
        return configs.publish(request.toParameters(), principal.getName());
    }
}
