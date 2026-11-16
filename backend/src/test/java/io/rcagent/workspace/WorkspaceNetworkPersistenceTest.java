package io.rcagent.workspace;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WorkspaceNetworkPersistenceTest {
    @Test void networkIntentIsOperationOwnedAndDiscoveredIdsCannotReplaceExistingIdentity() throws Exception {
        var config=new org.apache.ibatis.session.Configuration(); config.getTypeHandlerRegistry().register(io.rcagent.common.mybatis.UuidTypeHandler.class);
        try(var stream=getClass().getClassLoader().getResourceAsStream("mappers/WorkspaceNetworkMapper.xml")) {
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(stream,config,"mappers/WorkspaceNetworkMapper.xml",config.getSqlFragments()).parse();
        }
        assertThat(sql(config,"reserve")).contains("FROM workspace_operation", "task_id=?", "run_id=?", "state='EXECUTING'", "pinned_ipv4");
        assertThat(sql(config,"proxy")).contains("proxy_id IS NULL OR proxy_id=?", "'CLEANUP_PENDING'");
        assertThat(sql(config,"network")).contains("network_id IS NULL OR network_id=?", "'CLEANUP_PENDING'");
        assertThat(sql(config,"beginNetwork")).contains("AND NOT network_started");
        assertThat(sql(config,"beginProxy")).contains("AND NOT proxy_started");
        assertThat(sql(config,"list")).contains("network_started", "proxy_started", "task_id=?", "LIMIT 50").doesNotContain("SELECT *");
    }
    @Test void emptyDeploymentTargetListBindsToOfflineDefault() {
        var source=new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(Map.of(
            "rcagent.workspace.enabled","false","rcagent.workspace.daemon","unix:///var/run/docker.sock","rcagent.workspace.image","image",
            "rcagent.workspace.network-targets","","rcagent.workspace.proxy-image","proxy"));
        var settings=new org.springframework.boot.context.properties.bind.Binder(source).bind("rcagent.workspace",org.springframework.boot.context.properties.bind.Bindable.of(WorkspaceProperties.class)).get();
        assertThat(settings.networkTargets()).isEmpty(); assertThat(settings.enabled()).isFalse();
    }
    private static String sql(org.apache.ibatis.session.Configuration config,String name) {
        return config.getMappedStatement(WorkspaceNetworkMapper.class.getName()+"."+name).getBoundSql(Map.of()).getSql().replaceAll("\\s+"," ");
    }
}
