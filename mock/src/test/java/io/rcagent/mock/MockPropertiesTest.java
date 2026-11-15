package io.rcagent.mock;

import org.junit.jupiter.api.Test;
import java.net.URI;
import static org.assertj.core.api.Assertions.*;

class MockPropertiesTest {
    @Test void credentialsAreDistinctValidatedAndRedacted() {
        String token="placeholder-ingestion-token-not-a-secret";
        var config=new MockProperties(URI.create("http://localhost:4318/"),token,token,1000,3,true);
        try (var factory=jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(config)).isNotEmpty();
            assertThat(factory.getValidator().validate(config).toString()).doesNotContain(token);
        }
        assertThat(config.toString()).doesNotContain(token);
        assertThat(new MockProperties(URI.create("http://localhost:4318/"),token,"placeholder-control-token-not-a-secret",1000,3,true).isCredentialConfigurationValid()).isTrue();
    }
    @Test void endpointsCannotEmbedSecretsOrAmbiguousPaths() {
        for (String uri:new String[]{"http://user:password@collector/","http://collector/?token=example","http://collector/prefix","file:///tmp/"}) {
            assertThat(new MockProperties(URI.create(uri),"","",1000,3,false).isCollectorUrlValid()).isFalse();
        }
    }
}
