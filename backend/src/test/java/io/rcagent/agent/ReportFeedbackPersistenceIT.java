package io.rcagent.agent;

import io.rcagent.agent.store.ReportFeedbackMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real disposable PostgreSQL: publication gating and the (run, submitter) upsert are SQL behaviour. */
@Testcontainers
class ReportFeedbackPersistenceIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    static class Config {
        @Bean HikariDataSource dataSource() {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(pg.getJdbcUrl());
            ds.setUsername(pg.getUsername());
            ds.setPassword(pg.getPassword());
            return ds;
        }
        @Bean SqlSessionTemplate session(HikariDataSource ds) throws Exception {
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(new ClassPathResource("mappers/ReportFeedbackMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }
        @Bean ReportFeedbackService feedback(SqlSessionTemplate session) {
            return new ReportFeedbackService(session.getMapper(ReportFeedbackMapper.class));
        }
    }

    AnnotationConfigApplicationContext ctx;
    JdbcTemplate db;
    ReportFeedbackService feedback;

    @BeforeEach void setup() {
        ctx = new AnnotationConfigApplicationContext(Config.class);
        var ds = ctx.getBean(HikariDataSource.class);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE report_feedback, agent_report, diagnosis_task CASCADE");
        feedback = ctx.getBean(ReportFeedbackService.class);
    }

    @AfterEach void close() { ctx.close(); }

    /** A COMPLETED task whose completed_run is the published agent_report. */
    private record Published(UUID task, UUID run) {}

    private Published published(String reportContent) {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,status,completed_run)"
                + " VALUES (?,'symptom','orders',now()-interval '1 hour',now(),'admin',now(),'COMPLETED',?)", task, run);
        db.update("INSERT INTO agent_report(run_id,task_id,content) VALUES (?,?,?)", run, task, reportContent);
        return new Published(task, run);
    }

    private int count(String sql) { return db.queryForObject(sql, Integer.class); }

    @Test
    void publishedReportAcceptsFeedbackBoundToItsRunAndPrincipal() {
        var published = published("{\"verdict\":\"INSUFFICIENT_EVIDENCE\"}");

        var saved = feedback.submit(published.task(), "operator", false, "连接池配置遗漏", "人工确认");

        assertThat(saved.runId()).isEqualTo(published.run());
        assertThat(saved.taskId()).isEqualTo(published.task());
        assertThat(saved.accurate()).isFalse();
        assertThat(saved.actualRootCause()).isEqualTo("连接池配置遗漏");
        assertThat(saved.note()).isEqualTo("人工确认");
        assertThat(saved.submittedBy()).isEqualTo("operator");
        assertThat(saved.submittedAt()).isNotNull();
        assertThat(saved.updatedAt()).isNotNull();
        assertThat(feedback.list(published.task())).containsExactly(saved);
    }

    @Test
    void unpublishedReportRejectsFeedbackWithoutPersistingIt() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,status)"
                + " VALUES (?,'symptom','orders',now()-interval '1 hour',now(),'admin',now(),'RUNNING')", task);
        db.update("INSERT INTO agent_report(run_id,task_id,content) VALUES (?,?,'{}')", run, task);

        assertThatThrownBy(() -> feedback.submit(task, "operator", true, null, null))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.code()).isEqualTo("REPORT_NOT_PUBLISHED");
                    assertThat(error.status().value()).isEqualTo(409);
                });
        assertThat(feedback.list(task)).isEmpty();
        assertThat(count("SELECT count(*) FROM report_feedback")).isZero();
    }

    @Test
    void onlyTheReportOfTheCompletedRunCountsAsPublished() {
        UUID task = UUID.randomUUID(), completedRun = UUID.randomUUID(), draftRun = UUID.randomUUID();
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,status,completed_run)"
                + " VALUES (?,'symptom','orders',now()-interval '1 hour',now(),'admin',now(),'COMPLETED',?)", task, completedRun);
        db.update("INSERT INTO agent_report(run_id,task_id,content) VALUES (?,?,'{}')", draftRun, task);

        assertThatThrownBy(() -> feedback.submit(task, "operator", true, null, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo("REPORT_NOT_PUBLISHED"));
        assertThat(count("SELECT count(*) FROM report_feedback")).isZero();
    }

    @Test
    void resubmissionOverwritesTheSameRowAndRefreshesUpdatedAt() {
        var published = published("{}");
        var first = feedback.submit(published.task(), "operator", false, "旧根因", "旧备注");
        db.update("UPDATE report_feedback SET submitted_at=clock_timestamp()-interval '1 hour',"
                + " updated_at=clock_timestamp()-interval '1 hour' WHERE id=?", first.id());

        var second = feedback.submit(published.task(), "operator", true, "新根因", null);

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.accurate()).isTrue();
        assertThat(second.actualRootCause()).isEqualTo("新根因");
        assertThat(second.note()).isNull();
        assertThat(second.submittedAt()).isBefore(second.updatedAt());
        assertThat(count("SELECT count(*) FROM report_feedback")).isOne();
        assertThat(feedback.list(published.task())).singleElement().isEqualTo(second);
    }

    @Test
    void differentSubmittersKeepSeparateFeedbackForTheSameReport() {
        var published = published("{}");

        feedback.submit(published.task(), "alice", true, null, null);
        feedback.submit(published.task(), "bob", false, "下游超时", "需复核");

        assertThat(feedback.list(published.task()))
                .extracting(ReportFeedbackService.ReportFeedbackView::submittedBy)
                .containsExactlyInAnyOrder("alice", "bob");
    }

    @Test
    void feedbackNeverChangesThePublishedReportContent() {
        var published = published("{\"verdict\":\"CANDIDATES\"}");

        feedback.submit(published.task(), "operator", false, "另一个根因", null);

        assertThat(db.queryForObject(
                "SELECT content FROM agent_report WHERE run_id=?", String.class, published.run()))
                .isEqualTo("{\"verdict\":\"CANDIDATES\"}");
    }
}
