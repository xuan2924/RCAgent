package io.rcagent.task;

import org.apache.ibatis.annotations.*;

import java.util.*;

@Mapper
public interface OutboxMapper {
    List<OutboxEntry> claim(@Param("token") UUID token);

    int sent(@Param("ids") List<UUID> ids, @Param("token") UUID token);

    int retry(@Param("ids") List<UUID> ids, @Param("token") UUID token);
}
