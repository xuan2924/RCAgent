package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.mybatis.UuidTypeHandler;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

class RemediationPersistenceTest {
    @Test
    void intentIsPublishedReportBoundAndInterruptedWorkNeverBecomesReplayable() throws Exception {
        var config = new Configuration();
        config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        String path = "mappers/RemediationMapper.xml";
        try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        String insert =
                config.getMappedStatement("io.rcagent.remediation.RemediationMapper.insert")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(insert)
                .contains(
                        "t.status='COMPLETED'",
                        "t.completed_run=?",
                        "t.service IN ('mock-orders','mock-gateway')",
                        "ON CONFLICT DO NOTHING");
        String find =
                config.getMappedStatement("io.rcagent.remediation.RemediationMapper.find")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(find)
                .contains("deadline_at<clock_timestamp() THEN 'UNCERTAIN'", "task_id=? AND id=?");
        try (var stream =
                getClass()
                        .getClassLoader()
                        .getResourceAsStream("db/migration/V1__core_schema.sql")) {
            assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                    .contains(
                            "UNIQUE INDEX simulated_remediation_source",
                            "source_epoch, expected_revision",
                            "WHERE state IN ('EXECUTING','APPLIED','UNCERTAIN')")
                    .doesNotContain("CHECK(target='mock-orders')", "CHECK (target='mock-orders')");
        }
    }
}
