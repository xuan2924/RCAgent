package io.rcagent.agent.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

/** Single-row persisted agent settings. */
@Mapper
public interface AgentSettingsMapper {
    Optional<String> configuration();

    int configure(@Param("content") String content);
}
