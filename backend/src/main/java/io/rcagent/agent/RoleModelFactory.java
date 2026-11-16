package io.rcagent.agent;

import java.util.Set;

@FunctionalInterface
public interface RoleModelFactory {
    DiagnosticModel create(DiagnosticRole role, Set<String> allowedTools);
}
