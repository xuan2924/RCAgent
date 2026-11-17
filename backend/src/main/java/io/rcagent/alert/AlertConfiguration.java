package io.rcagent.alert;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.UUID;

@Configuration
public class AlertConfiguration {
    @Bean
    Clock alertClock() {
        return Clock.systemUTC();
    }

    @Bean
    AlertNormalizer alertNormalizer(ObjectMapper json, AlertProperties config) {
        return new AlertNormalizer(json, config.source());
    }

    @Bean
    AlertPlanner alertPlanner(AlertProperties config) {
        return new AlertPlanner(
                new AlertTaskPolicy(Duration.ofSeconds(config.cooldownSeconds())),
                Duration.ofSeconds(config.windowSeconds()),
                UUID::randomUUID);
    }

    @Bean
    TransactionTemplate alertTransactions(PlatformTransactionManager manager) {
        var transactions = new TransactionTemplate(manager);
        transactions.setTimeout(10);
        return transactions;
    }
}
