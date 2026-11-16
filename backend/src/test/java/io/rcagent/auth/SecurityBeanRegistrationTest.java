package io.rcagent.auth;

import io.rcagent.alert.AlertSecurity;
import io.rcagent.telemetry.IngestionSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.annotation.ConfigurationClassPostProcessor;
import org.springframework.core.type.filter.AssignableTypeFilter;

import static org.junit.jupiter.api.Assertions.*;

class SecurityBeanRegistrationTest {
    @Test
    void componentScannedSecurityConfigurationsDoNotCollideWithTheirFilterChains() {
        var registry = new DefaultListableBeanFactory();
        registry.setAllowBeanDefinitionOverriding(false);
        var scanner = new ClassPathBeanDefinitionScanner(registry, false);
        scanner.addIncludeFilter(new AssignableTypeFilter(AlertSecurity.class));
        scanner.addIncludeFilter(new AssignableTypeFilter(IngestionSecurity.class));
        scanner.scan("io.rcagent.alert", "io.rcagent.telemetry");
        assertDoesNotThrow(() -> new ConfigurationClassPostProcessor().postProcessBeanDefinitionRegistry(registry));
        assertTrue(registry.containsBeanDefinition("alertSecurity"));
        assertTrue(registry.containsBeanDefinition("ingestionSecurity"));
        assertTrue(registry.containsBeanDefinition("alertSecurityFilterChain"));
        assertTrue(registry.containsBeanDefinition("ingestionSecurityFilterChain"));
    }
}
