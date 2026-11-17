package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.Map;

class ModelPropertiesTest {
    @Test
    void documentedComposeEnvironmentNamesBindThroughApplicationAliases() throws Exception {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(
                        new SystemEnvironmentPropertySource(
                                "test-environment",
                                Map.of(
                                        "RCAGENT_MODEL_API_KEY",
                                        "test-placeholder-not-a-secret",
                                        "RCAGENT_MODEL_BASE_URL",
                                        "https://model.example.invalid")));
        for (var source :
                new YamlPropertySourceLoader()
                        .load("application", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        var properties = Binder.get(environment).bind("rcagent.model", ModelProperties.class).get();
        assertThat(properties.apiKey()).isEqualTo("test-placeholder-not-a-secret");
        assertThat(properties.baseUrl()).isEqualTo("https://model.example.invalid");
        assertThat(properties.toString()).doesNotContain(properties.apiKey());
    }
}
