package io.rcagent.alert;

import io.rcagent.common.BusinessException;

import org.slf4j.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.Objects;

@Service
public class AlertIngestion {
    private static final Logger LOG = LoggerFactory.getLogger(AlertIngestion.class);
    private final AlertNormalizer normalizer;
    private final AlertPlanner planner;
    private final AlertStore store;
    private final TransactionOperations transactions;
    private final Clock clock;

    public AlertIngestion(
            AlertNormalizer normalizer,
            AlertPlanner planner,
            AlertStore store,
            @Qualifier("alertTransactions") TransactionOperations transactions,
            @Qualifier("alertClock") Clock clock) {
        this.normalizer = normalizer;
        this.planner = planner;
        this.store = store;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** Existing callers stay on the Alertmanager attribution. */
    public AlertPlan.Receipt accept(AlertWebhook webhook) {
        return accept("alertmanager", webhook);
    }

    /** {@code sourceType} is the real adapter name (alertmanager / generic), used for task attribution. */
    public AlertPlan.Receipt accept(String sourceType, AlertWebhook webhook) {
        var receivedAt = clock.instant();
        var batch = normalizer.normalize(webhook);
        AlertPlan plan;
        try {
            // Transaction 1: archive only. Never depends on task quota.
            plan = Objects.requireNonNull(
                    transactions.execute(
                            transaction -> {
                                var snapshot = store.lockSnapshot(batch);
                                var planned = planner.plan(batch, snapshot, receivedAt, sourceType);
                                store.archive(planned.archivePart());
                                return planned;
                            }));
        } catch (DataAccessException | TransactionException uncertain) {
            LOG.warn("Alert archive uncertain for {} events ({})", batch.notices().size(), uncertain.getClass().getSimpleName());
            throw new BusinessException("ALERT_ARCHIVE_UNAVAILABLE", "告警归档结果尚不能确认，请以相同内容重试", HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (plan.tasks().isEmpty()) return plan.receipt();
        try {
            // Transaction 2: under the admission lock, re-decide each candidate against its group's locked task, then
            // write new tasks and links. A refusal leaves the committed archive untouched.
            var committed = Objects.requireNonNull(
                    transactions.execute(
                            transaction -> {
                                var linked = planner.link(plan, store.lockTaskTargets(plan), receivedAt);
                                store.createTasks(linked.taskPart());
                                return linked;
                            }));
            return committed.receipt();
        } catch (BusinessException refused) {
            if (!"ALERT_QUEUE_FULL".equals(refused.code())) throw refused;
            LOG.warn("Alert tasks not created, quota full: {} tasks", plan.tasks().size());
            return recorded(plan, AlertTaskPolicy.Action.QUEUE_FULL);
        } catch (DataAccessException | TransactionException uncertain) {
            LOG.warn("Alert task creation uncertain ({}), archive is committed", uncertain.getClass().getSimpleName());
            return recorded(plan, AlertTaskPolicy.Action.TASK_CREATE_FAILED);
        }
    }

    private AlertPlan.Receipt recorded(AlertPlan plan, AlertTaskPolicy.Action reason) {
        var receipt = plan.withoutTasks(reason);
        var ids = receipt.items().stream().filter(i -> i.action() == reason).map(AlertPlan.Item::eventId).distinct().toList();
        try {
            transactions.executeWithoutResult(t -> store.recordNoTask(ids, reason));
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("No-task reason {} not persisted for {} events ({})", reason, ids.size(), failure.getClass().getSimpleName());
        }
        return receipt;
    }
}
