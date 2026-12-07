package io.rcagent.knowledge;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Dedicated single-thread scheduler: a long embedding batch never blocks task or verification work. */
@Configuration
@EnableConfigurationProperties(KnowledgeIndexProperties.class)
public class KnowledgeIndexConfiguration {
    @Bean ThreadPoolTaskScheduler knowledgeIndexScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("knowledge-index-");
        return scheduler;
    }
}
