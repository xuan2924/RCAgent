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
    AlertNormalizer alertNormalizer(ObjectMapper json, AlertProperties config, io.rcagent.alias.ServiceAliasService aliases) {
        return new AlertNormalizer(json, config.source(), name -> aliases.resolve(name, null).service());
    }

    @Bean
    AlertPlanner alertPlanner(AlertProperties config) {
        return new AlertPlanner(
                new AlertTaskPolicy(),
                Duration.ofSeconds(config.windowSeconds()),
                Duration.ofSeconds(config.cooldownSeconds()),
                UUID::randomUUID);
    }

    @Bean
    TransactionTemplate alertTransactions(PlatformTransactionManager manager) {
        var transactions = new TransactionTemplate(manager);
        transactions.setTimeout(10);
        return transactions;
    }
}
