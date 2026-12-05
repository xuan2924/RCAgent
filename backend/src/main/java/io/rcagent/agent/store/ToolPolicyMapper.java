package io.rcagent.agent.store;

import org.apache.ibatis.annotations.*;

import java.util.Optional;

/** Single-row tool policy persistence, separate from the retired in-run approval store. */
@Mapper
public interface ToolPolicyMapper {
    Optional<String> policy();

    void policyUpdate(@Param("content") String content);
}
