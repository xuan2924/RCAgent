package io.rcagent.workspace;

import io.rcagent.common.BusinessException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WorkspaceNetworkPolicyTest {
    @Test void onlyExactDeploymentAllowedHttpsAuthorityCanBeConfirmed() {
        var policy=new WorkspaceNetworkPolicy(Set.of("docs.example.org:443"));
        assertThat(policy.requireAllowed("docs.example.org:443").host()).isEqualTo("docs.example.org");
        for(String invalid:List.of("evil.example.org:443","docs.example.org:80","127.0.0.1:443","*.example.org:443","DOCS.example.org:443","docs.example.org:443\nhttp_access allow all","user@docs.example.org:443"))
            assertThatThrownBy(() -> policy.requireAllowed(invalid)).isInstanceOf(BusinessException.class);
    }
    @Test void pinsOnlyPublicIpv4AndRejectsMixedPrivateResultsWithoutAnyRealDns() throws Exception {
        var publicIp=java.net.InetAddress.getByAddress(new byte[]{8,8,8,8});
        assertThat(WorkspaceNetworkPolicy.pinIpv4(new java.net.InetAddress[]{publicIp,java.net.InetAddress.getByAddress(new byte[16])})).isEqualTo("8.8.8.8");
        for(byte[] bytes:List.of(new byte[]{127,0,0,1},new byte[]{10,0,0,1},new byte[]{100,64,0,1},new byte[]{(byte)169,(byte)254,0,1},new byte[]{(byte)192,(byte)168,0,1},new byte[]{(byte)224,0,0,1})) {
            var privateIp=java.net.InetAddress.getByAddress(bytes);
            assertThatThrownBy(() -> WorkspaceNetworkPolicy.pinIpv4(new java.net.InetAddress[]{publicIp,privateIp})).isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> WorkspaceNetworkPolicy.pinIpv4(new java.net.InetAddress[]{java.net.InetAddress.getByAddress(new byte[16])})).isInstanceOf(BusinessException.class);
    }
    @Test void networkAndProxyDenyHostBridgePrivateTargetsIpv6AndUnauthorisedMethods() {
        assertThat(WorkspaceNetworkPolicy.internalNetworkOptions()).containsEntry("com.docker.network.bridge.gateway_mode_ipv4","isolated");
        String configuration=WorkspaceNetworkPolicy.proxyConfiguration(new WorkspaceNetworkPolicy.Target("docs.example.org",443));
        assertThat(configuration).contains("acl permitted_host dstdomain -n docs.example.org","acl permitted_port port 443","acl connect_method method CONNECT",
            "100.64.0.0/10","169.254.0.0/16","::/0","http_access deny nonpublic","http_access deny all");
        assertThat(configuration.indexOf("http_access deny !permitted_host")).isLessThan(configuration.indexOf("http_access deny nonpublic"));
        assertThat(configuration.indexOf("http_access deny nonpublic")).isLessThan(configuration.indexOf("http_access allow permitted_host"));
        assertThat(configuration).contains("dns_nameservers 127.0.0.1","hosts_file /tmp/hosts");
    }
}
