package io.rcagent.task;

import java.util.Optional;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RuntimeConfigMapper {
    long insertNext(@Param("content") String content, @Param("createdBy") String createdBy);

    Optional<RuntimeConfigRow> current();

    Optional<RuntimeConfigRow> forTask(@Param("taskId") UUID taskId);
}
