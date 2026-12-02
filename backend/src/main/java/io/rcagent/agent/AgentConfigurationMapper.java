package io.rcagent.agent;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

/** Single-row persisted agent model configuration. */
@Mapper
public interface AgentConfigurationMapper {
    Optional<String> configuration();

    int configure(@Param("content") String content);
}
