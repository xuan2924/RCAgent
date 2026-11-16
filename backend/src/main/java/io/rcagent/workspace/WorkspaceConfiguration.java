package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableConfigurationProperties(WorkspaceProperties.class)
public class WorkspaceConfiguration {
    @Bean(destroyMethod="close") DockerWorkspaceExecutor workspaceExecutor(WorkspaceProperties properties,MyBatisWorkspaceJournal journal,ObjectMapper json) {
        return new DockerWorkspaceExecutor(new WorkspaceDockerClientFactory(properties.daemon()),journal,properties.image(),json);
    }
    @Bean(destroyMethod="close") DockerWorkspaceSessions workspaceSessions(WorkspaceProperties properties,WorkspaceSessionStore store,ObjectMapper json) {
        return new DockerWorkspaceSessions(store,new WorkspaceDockerClientFactory(properties.daemon()),properties.image(),json);
    }
    @Bean ThreadPoolTaskScheduler workspaceCleanupScheduler() {
        var scheduler=new ThreadPoolTaskScheduler(); scheduler.setPoolSize(1); scheduler.setThreadNamePrefix("workspace-cleanup-"); return scheduler;
    }
}
