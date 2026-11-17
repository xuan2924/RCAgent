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

    public AlertPlan.Receipt accept(AlertWebhook webhook) {
        var receivedAt = clock.instant();
        var batch = normalizer.normalize(webhook);
        try {
            return Objects.requireNonNull(
                    transactions.execute(
                            transaction -> {
                                var snapshot = store.lockSnapshot(batch);
                                var plan = planner.plan(batch, snapshot, receivedAt);
                                store.persist(plan);
                                return plan.receipt();
                            }));
        } catch (DataAccessException | TransactionException uncertain) {
            LOG.warn(
                    "Alert archive uncertain for {} events ({})",
                    batch.notices().size(),
                    uncertain.getClass().getSimpleName());
            throw new BusinessException(
                    "ALERT_ARCHIVE_UNAVAILABLE",
                    "告警归档结果尚不能确认，请以相同内容重试",
                    HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
