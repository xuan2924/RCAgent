package io.rcagent.alert;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.Objects;

/** Arrival order is not source occurrence order. This policy never changes a diagnosis task. */
public final class AlertLifecycle {
    private AlertLifecycle() {}

    public enum Status {
        FIRING,
        RESOLVED
    }

    public enum Disposition {
        CURRENT,
        OLDER_OCCURRENCE,
        RESOLVED_DOMINATES,
        OLDER_RESOLUTION
    }

    public record Occurrence(Status status, Instant startsAt, Instant endsAt) {
        public Occurrence {
            if (status == null
                    || startsAt == null
                    || status == Status.RESOLVED && (endsAt == null || endsAt.isBefore(startsAt))
                    || status == Status.FIRING && endsAt != null) {
                throw new BusinessException(
                        "INVALID_ALERT_OCCURRENCE", "告警状态和发生/恢复时间无效", HttpStatus.BAD_REQUEST);
            }
        }
    }

    public record Decision(Occurrence current, Disposition disposition) {
        public boolean eligibleFiring() {
            return disposition == Disposition.CURRENT && current.status() == Status.FIRING;
        }
    }

    public static Decision advance(Occurrence current, Occurrence incoming) {
        Objects.requireNonNull(incoming);
        if (current == null || incoming.startsAt().isAfter(current.startsAt())) {
            return new Decision(incoming, Disposition.CURRENT);
        }
        if (incoming.startsAt().isBefore(current.startsAt())) {
            return new Decision(current, Disposition.OLDER_OCCURRENCE);
        }
        if (current.status() == Status.RESOLVED) {
            if (incoming.status() == Status.FIRING) {
                return new Decision(current, Disposition.RESOLVED_DOMINATES);
            }
            if (incoming.endsAt().isBefore(current.endsAt())) {
                return new Decision(current, Disposition.OLDER_RESOLUTION);
            }
        }
        return new Decision(incoming, Disposition.CURRENT);
    }
}
