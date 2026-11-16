package io.rcagent.workspace;

import io.rcagent.common.BusinessException;
import java.util.*;
import org.springframework.http.HttpStatus;

/** The optional network target is part of the exact approved operation, never a broad internet switch. */
public final class WorkspaceNetworkPolicy {
    public record Target(String host, int port) {
        public Target {
            if (host==null || !host.equals(host.toLowerCase(Locale.ROOT)) || host.length()>253
                || !host.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")
                || host.matches("[0-9.]+") || port!=443) throw denied();
        }
        public String authority() { return host+":"+port; }
    }
    private final Set<String> allowed;
    public WorkspaceNetworkPolicy(Set<String> allowedAuthorities) {
        allowed=Set.copyOf(allowedAuthorities);
        for(String authority:allowed) parseTarget(authority);
    }
    public Target requireAllowed(String authority) {
        Target target=parseTarget(authority);
        if (!allowed.contains(target.authority())) throw denied();
        return target;
    }
    public static Target parseTarget(String authority) {
        if(authority==null || !authority.endsWith(":443")) throw denied();
        return new Target(authority.substring(0,authority.length()-4),443);
    }
    public static String pinIpv4(java.net.InetAddress[] resolved) {
        String selected=null;
        for(var address:resolved) {
            byte[] bytes=address.getAddress();
            if(bytes.length!=4) continue; // IPv6 never enters the operation's static host mapping.
            int a=Byte.toUnsignedInt(bytes[0]), b=Byte.toUnsignedInt(bytes[1]), c=Byte.toUnsignedInt(bytes[2]);
            if(a==0 || a==10 || a==127 || a>=224 || a==100 && b>=64 && b<=127 || a==169 && b==254
                || a==172 && b>=16 && b<=31 || a==192 && (b==168 || b==0 && (c==0 || c==2) || b==88 && c==99)
                || a==198 && (b==18 || b==19 || b==51 && c==100) || a==203 && b==0 && c==113) throw denied();
            if(selected==null) selected=address.getHostAddress();
        }
        if(selected==null) throw denied();
        return selected;
    }
    public static Map<String,String> internalNetworkOptions() {
        // Plain internal mode still exposes host listeners on the bridge; isolated removes its host address.
        return Map.of("com.docker.network.bridge.gateway_mode_ipv4","isolated",
            "com.docker.network.bridge.gateway_mode_ipv6","isolated");
    }
    public static String proxyConfiguration(Target target) {
        return """
            http_port 3128
            hosts_file /tmp/hosts
            dns_nameservers 127.0.0.1
            visible_hostname rcagent-operation-proxy
            pid_filename /tmp/squid.pid
            cache_effective_user proxy
            cache_effective_group proxy
            coredump_dir /tmp
            connect_timeout 5 seconds
            request_timeout 10 seconds
            read_timeout 30 seconds
            access_log none
            cache_log /dev/null
            cache_store_log none
            cache deny all
            cache_mem 8 MB
            maximum_object_size 0 KB
            shutdown_lifetime 0 seconds
            forwarded_for delete
            via off
            request_header_access Authorization deny all
            request_header_access Proxy-Authorization deny all
            acl permitted_host dstdomain -n %s
            acl permitted_port port 443
            acl connect_method method CONNECT
            acl nonpublic dst 0.0.0.0/8 10.0.0.0/8 100.64.0.0/10 127.0.0.0/8 169.254.0.0/16 172.16.0.0/12 192.0.0.0/24 192.0.2.0/24 192.168.0.0/16 198.18.0.0/15 198.51.100.0/24 203.0.113.0/24 224.0.0.0/4 240.0.0.0/4 ::/0
            http_access deny !permitted_host
            http_access deny !permitted_port
            http_access deny !connect_method
            http_access deny nonpublic
            http_access allow permitted_host permitted_port connect_method
            http_access deny all
            """.formatted(target.host());
    }
    private static BusinessException denied() {
        return new BusinessException("WORKSPACE_NETWORK_DENIED","仅允许部署白名单内、当前操作显式确认的完整HTTPS目标；不接受IP、通配符或内网授权",HttpStatus.FORBIDDEN);
    }
}
