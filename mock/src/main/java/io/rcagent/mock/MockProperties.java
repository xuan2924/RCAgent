package io.rcagent.mock;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import java.net.URI;

@Validated
@ConfigurationProperties("rcagent.mock")
public record MockProperties(@NotNull URI collectorUrl,String ingestionToken,String controlToken,
        @Min(1000) @Max(60000) long intervalMillis,@Min(1) @Max(5) int maxAttempts,boolean enabled,URI changeWebhookUrl) {
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public MockProperties {}

    public MockProperties(URI collectorUrl,String ingestionToken,String controlToken,long intervalMillis,int maxAttempts,boolean enabled) {
        this(collectorUrl,ingestionToken,controlToken,intervalMillis,maxAttempts,enabled,null);
    }
    @AssertTrue(message="Use distinct valid ingestion/control Bearer credentials of 32–1000 characters")
    public boolean isCredentialConfigurationValid() {
        return validToken(ingestionToken) && validToken(controlToken) && !ingestionToken.equals(controlToken);
    }
    @AssertTrue(message="Change webhook must be empty or an HTTP(S) URL without credentials/query/fragment")
    public boolean isChangeWebhookValid() {
        return changeWebhookUrl==null || ("http".equals(changeWebhookUrl.getScheme())||"https".equals(changeWebhookUrl.getScheme()))
                && changeWebhookUrl.getHost()!=null && changeWebhookUrl.getUserInfo()==null
                && changeWebhookUrl.getQuery()==null && changeWebhookUrl.getFragment()==null;
    }
    @AssertTrue(message="Collector URL must be HTTP(S), end with /, and have no credentials/query/fragment")
    public boolean isCollectorUrlValid() {
        return collectorUrl!=null && ("http".equals(collectorUrl.getScheme()) || "https".equals(collectorUrl.getScheme()))
                && collectorUrl.getHost()!=null && collectorUrl.getUserInfo()==null && collectorUrl.getQuery()==null && collectorUrl.getFragment()==null
                && collectorUrl.getPath().endsWith("/");
    }
    private boolean validToken(String value) { return value!=null && value.length()>=32 && value.length()<=1000 && value.matches("[A-Za-z0-9._~+/-]+=*"); }
    @Override public String toString() { return "MockProperties[collectorUrl=configured, ingestionToken=REDACTED, controlToken=REDACTED, intervalMillis="+intervalMillis+", maxAttempts="+maxAttempts+", enabled="+enabled+"]"; }
}
