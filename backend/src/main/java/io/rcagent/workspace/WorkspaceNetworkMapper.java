package io.rcagent.workspace;

import java.time.Instant;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface WorkspaceNetworkMapper {
    record Row(UUID operationId,UUID taskId,UUID runId,String target,String pinnedIpv4,String networkName,String networkId,boolean networkStarted,String proxyName,String proxyId,boolean proxyStarted,String state,Instant createdAt) {}
    int reserve(@Param("operation") UUID operation,@Param("task") UUID task,@Param("run") UUID run,@Param("target") String target,@Param("ip") String ip,@Param("network") String network,@Param("proxy") String proxy);
    int beginNetwork(@Param("operation") UUID operation);
    int beginProxy(@Param("operation") UUID operation);
    int network(@Param("operation") UUID operation,@Param("id") String id);
    int proxy(@Param("operation") UUID operation,@Param("id") String id);
    int state(@Param("operation") UUID operation,@Param("state") String state);
    Optional<Row> find(@Param("operation") UUID operation);
    List<Row> list(@Param("task") UUID task);
    Optional<Row> pending(@Param("task") UUID task,@Param("run") UUID run);
}
