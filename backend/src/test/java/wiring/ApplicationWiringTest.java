package wiring;
import io.rcagent.RcAgentApplication;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.AbstractKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ApplicationWiringTest {
    private final WebApplicationContextRunner application = new WebApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withAllowBeanDefinitionOverriding(false)
        .withUserConfiguration(RcAgentApplication.class, OfflineBoundaries.class)
        .withPropertyValues("spring.flyway.enabled=false", "rcagent.scheduling.worker-enabled=false", "spring.kafka.listener.auto-startup=false",
            "spring.kafka.admin.auto-create=false", "VIEWER_PASSWORD_HASH=$2a$12$.....................................................", "OPERATOR_PASSWORD_HASH=$2a$12$.....................................................",
            "APPROVER_PASSWORD_HASH=$2a$12$.....................................................","ADMIN_USERNAME=wiring-admin",
            "ADMIN_PASSWORD_HASH=$2a$12$.....................................................",
            "DATABASE_PASSWORD=synthetic", "CLICKHOUSE_PASSWORD=synthetic", "INGESTION_TOKEN=synthetic-ingestion-token-000000000000",
            "ALERT_SOURCE_ID=wiring-source",
            "RCAGENT_MODEL_API_KEY=", "RCAGENT_EMBEDDING_API_KEY=",
            "CLICKHOUSE_URL=http://clickhouse.invalid:8123/", "KAFKA_BOOTSTRAP_SERVERS=kafka.invalid:9092",
            "RCAGENT_EMBEDDING_BASE_URL=https://embedding.invalid/v1")
        // Canonical system properties outrank ambient environment variables in Spring's precedence.
        .withSystemProperties("rcagent.embedding.space-id=wiring-space");

    @Test void actualApplicationScansBindsAndSelectsSecurityChainsWithoutExternalIo() {
        application.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(io.rcagent.task.TaskWorker.class);
            assertThat(context.containsBean("diagnosisTopic")).isFalse();
            assertThat(context.getBean(org.springframework.security.core.userdetails.UserDetailsService.class)
                .loadUserByUsername("wiring-admin").getUsername()).isEqualTo("wiring-admin");
            assertThat(context.getBean(io.rcagent.alert.AlertProperties.class).source()).isEqualTo("wiring-source");
            assertThat(context.getBean(io.rcagent.alert.AlertProperties.class).maxConcurrentWebhooks())
                .as("shipped webhook ingress capacity").isEqualTo(16);
            assertThat(context.getBean(io.rcagent.knowledge.EmbeddingProperties.class).spaceId()).isEqualTo("wiring-space");
            assertThat(context.getBeansOfType(io.rcagent.knowledge.EmbeddingProvider.class)).hasSize(1);
            assertThat(context.getBeansOfType(io.rcagent.task.DiagnosticExecutor.class)).hasSize(1);
            var security = context.getBean("springSecurityFilterChain", FilterChainProxy.class);
            var request = new MockHttpServletRequest("POST", "/api/ingest/logs");
            request.setServletPath("/api/ingest/logs");
            var chain = security.getFilterChains().stream().filter(c -> c.matches(request)).findFirst().orElseThrow();
            assertThat(chain.getFilters()).noneMatch(f -> f instanceof io.rcagent.common.BearerBodyBoundary);
            assertThat(context.getBeanNamesForType(org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class)).isNotEmpty();
            var mappings = context.getBean("requestMappingHandlerMapping", org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class).getHandlerMethods().keySet();
            assertThat(mappings).noneMatch(m -> m.getPatternValues().stream().anyMatch(p -> p.startsWith("/api/ingest")));
            assertThat(context.getBean(io.rcagent.knowledge.EmbeddingProvider.class).configured()).isFalse();
        });
    }

    @Test void duplicateProductionBeanNameIsRejected() {
        application.withUserConfiguration(ConflictingConfiguration.class).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("BeanDefinitionOverrideException");
        });
    }
    @Test void invalidEnvironmentBindingIsRejected() {
        application.withPropertyValues("ALERT_COOLDOWN_SECONDS=not-an-integer")
            .run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasStackTraceContaining("not-an-integer");
            });
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class ConflictingConfiguration { @Bean Object passwordEncoder() { return new Object(); } }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class OfflineBoundaries {
        @Bean DataSource dataSource() throws java.sql.SQLException {
            var metadata = mock(java.sql.DatabaseMetaData.class);
            when(metadata.getDatabaseProductName()).thenReturn("PostgreSQL");
            var connection = mock(java.sql.Connection.class, invocation -> switch (invocation.getMethod().getName()) {
                case "getMetaData" -> metadata;
                case "close" -> null;
                default -> throw new AssertionError("Unexpected SQL during wiring: " + invocation.getMethod().getName());
            });
            return mock(DataSource.class, invocation -> {
                if (invocation.getMethod().getName().equals("getConnection")) return connection;
                throw new AssertionError("Unexpected datasource access: " + invocation.getMethod().getName());
            });
        }
        @Bean static BeanFactoryPostProcessor noScheduledInvocations() {
            return factory -> ((org.springframework.beans.factory.support.BeanDefinitionRegistry) factory)
                .removeBeanDefinition("org.springframework.context.annotation.internalScheduledAnnotationProcessor");
        }
        @Bean static BeanPostProcessor noBrokerConnections() {
            return new BeanPostProcessor() {
                @Override public Object postProcessBeforeInitialization(Object bean, String name) {
                    if (bean instanceof KafkaAdmin admin) admin.setAutoCreate(false);
                    if (bean instanceof AbstractKafkaListenerContainerFactory<?, ?, ?> factory) factory.setAutoStartup(false);
                    return bean;
                }
            };
        }
    }
}
