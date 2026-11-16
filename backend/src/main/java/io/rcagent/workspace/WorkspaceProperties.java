package io.rcagent.workspace;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("rcagent.workspace")
public record WorkspaceProperties(boolean enabled,@NotBlank String daemon,@NotBlank String image,
                                  java.util.Set<String> networkTargets,@NotBlank String proxyImage) {
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public WorkspaceProperties {
        networkTargets=networkTargets==null?java.util.Set.of():java.util.Set.copyOf(networkTargets);
        new WorkspaceNetworkPolicy(networkTargets);
    }
    public WorkspaceProperties(boolean enabled,String daemon,String image) { this(enabled,daemon,image,java.util.Set.of(),"rcagent-workspace-proxy:v0"); }
}
