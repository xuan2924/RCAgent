package io.rcagent.telemetry.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/** The production watermark is shared through Redis so replicas and recovery read the same coverage truth. */
@Configuration
@EnableConfigurationProperties(IngestionWatermarkProperties.class)
public class IngestionWatermarkConfiguration {
    @Bean IngestionWatermark ingestionWatermark(StringRedisTemplate redis, ObjectMapper json, IngestionWatermarkProperties properties) {
        return new RedisIngestionWatermark(redis, json, properties.ttl(), properties.freshness());
    }
}
