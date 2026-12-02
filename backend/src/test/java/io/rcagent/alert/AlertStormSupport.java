package io.rcagent.alert;

import java.time.Duration;
import java.util.UUID;

/** Planner wiring shared by the storm ITs, kept in one place so the cooldown under test is explicit. */
final class AlertStormSupport {
    private AlertStormSupport() {}

    static AlertPlanner planner() {
        return new AlertPlanner(new AlertTaskPolicy(), Duration.ofMinutes(15), Duration.ofSeconds(300), UUID::randomUUID);
    }
}
