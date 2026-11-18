package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.mybatis.UuidTypeHandler;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.*;

class VerificationPersistenceTest {
    @Test
    void mappingBindsWindowClaimAndCompletionFence() throws Exception {
        var config = new Configuration();
        config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        try (var input =
                getClass().getClassLoader().getResourceAsStream("mappers/VerificationMapper.xml")) {
            new XMLMapperBuilder(
                            input,
                            config,
                            "mappers/VerificationMapper.xml",
                            config.getSqlFragments())
                    .parse();
        }
        var params = Map.of("token", UUID.randomUUID(), "task", UUID.randomUUID());
        String claim =
                config.getMappedStatement(VerificationMapper.class.getName() + ".claim")
                        .getBoundSql(params)
                        .getSql();
        assertThat(claim)
                .contains(
                        "state='WAITING'",
                        "evaluate_after<=clock_timestamp()",
                        "FOR UPDATE SKIP LOCKED LIMIT 1");
        String finish =
                config.getMappedStatement(VerificationMapper.class.getName() + ".finish")
                        .getBoundSql(params)
                        .getSql();
        assertThat(finish)
                .contains("state='CHECKING'", "claim_token=?", "claim_until>clock_timestamp()");
        String expire =
                config.getMappedStatement(VerificationMapper.class.getName() + ".expire")
                        .getBoundSql(params)
                        .getSql();
        assertThat(expire).contains("INSUFFICIENT_DATA", "CHECK_INTERRUPTED", "observations=NULL");
        assertThat(claim).contains("action_id,task_id,source_epoch,revision,window_start,window_end,evaluate_after,criteria,state,verdict,reason,observations,checked_at");
        String register =
                config.getMappedStatement(VerificationMapper.class.getName() + ".unregistered")
                        .getBoundSql(params)
                        .getSql();
        assertThat(register).contains("state='APPLIED'", "LIMIT 100", "actor,confirmed_at,completed_at,receipt,failure").doesNotContain("JOIN", "SELECT *");
        String registered =
                config.getMappedStatement(VerificationMapper.class.getName() + ".registered")
                        .getBoundSql(Map.of("ids", List.of(UUID.randomUUID(), UUID.randomUUID())))
                        .getSql();
        assertThat(registered).contains("action_id IN").doesNotContain("JOIN");
        String recheck =
                config.getMappedStatement(VerificationMapper.class.getName() + ".claimRecheck")
                        .getBoundSql(params)
                        .getSql();
        assertThat(recheck).contains("verdict=NULL,reason=NULL,observations=NULL,checked_at=NULL")
                .contains(
                        "task_id=?",
                        "action_id=?",
                        "state IN ('COMPLETE','WAITING')",
                        "evaluate_after<=clock_timestamp()");
    }
}
