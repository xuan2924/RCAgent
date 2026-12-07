package io.rcagent.attachment;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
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
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Real disposable PostgreSQL: task-scoped read-only text attachments. */
@Testcontainers
class AttachmentServiceIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean HikariDataSource dataSource() {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(pg.getJdbcUrl());
            ds.setUsername(pg.getUsername());
            ds.setPassword(pg.getPassword());
            return ds;
        }
        @Bean DataSourceTransactionManager transactions(HikariDataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean SqlSessionTemplate session(HikariDataSource ds) throws Exception {
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(new ClassPathResource("mappers/AttachmentMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }
        @Bean AttachmentService attachments(SqlSessionTemplate session) {
            return new AttachmentService(session.getMapper(AttachmentMapper.class));
        }
    }

    AnnotationConfigApplicationContext ctx;
    JdbcTemplate db;
    AttachmentService attachments;
    UUID task;

    @BeforeEach void setup() {
        ctx = new AnnotationConfigApplicationContext(Config.class);
        var ds = ctx.getBean(HikariDataSource.class);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task CASCADE");
        attachments = ctx.getBean(AttachmentService.class);
        task = UUID.randomUUID();
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,source_type,queue_deadline_at) "
                + "VALUES(?,'symptom','orders',now()-interval '1 minute',now(),'admin',now(),'MANUAL',now()+interval '10 minutes')", task);
    }

    @AfterEach void close() { ctx.close(); }

    @Test void uploadedTextIsListedAndReadInBoundedSlices() {
        attachments.upload(task, "app.log", "text/plain", "line1\nline2\n".getBytes(StandardCharsets.UTF_8), "admin");

        var listed = attachments.list(task);
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).filename()).isEqualTo("app.log");
        assertThat(listed.get(0).mediaType()).isEqualTo("text/plain");
        assertThat(listed.get(0).byteLength()).isEqualTo(12);
        assertThat(listed.get(0).uploadedBy()).isEqualTo("admin");

        var head = attachments.read(task, "app.log", 0, 5);
        assertThat(head.content()).isEqualTo("line1");
        assertThat(head.offset()).isZero();
        assertThat(head.totalChars()).isEqualTo(12);
        assertThat(head.nextOffset()).isEqualTo(5);

        var tail = attachments.read(task, "app.log", 5, 100);
        assertThat(tail.content()).isEqualTo("\nline2\n");
        assertThat(tail.nextOffset()).isNull();
    }

    private io.rcagent.common.BusinessException rejected(String filename, String mediaType, byte[] bytes) {
        return org.assertj.core.api.Assertions.catchThrowableOfType(
                io.rcagent.common.BusinessException.class,
                () -> attachments.upload(task, filename, mediaType, bytes, "admin"));
    }

    @Test void oversizedAttachmentIsRejectedWithExplicitErrorAndNothingStored() {
        var failure = rejected("big.log", "text/plain", new byte[1048577]);
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("ATTACHMENT_TOO_LARGE");
        assertThat(failure.status().value()).isEqualTo(413);
        assertThat(attachments.list(task)).isEmpty();
    }

    @Test void nonTextMediaTypeIsRejectedWithExplicitError() {
        var failure = rejected("run.sh", "application/x-sh", "echo hi".getBytes(StandardCharsets.UTF_8));
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("ATTACHMENT_TYPE_UNSUPPORTED");
        assertThat(failure.status().value()).isEqualTo(415);
        assertThat(attachments.list(task)).isEmpty();
    }

    @Test void duplicateFilenameInTheSameTaskIsRejectedAsConflict() {
        attachments.upload(task, "app.log", "text/plain", "a".getBytes(StandardCharsets.UTF_8), "admin");
        var failure = rejected("app.log", "text/plain", "b".getBytes(StandardCharsets.UTF_8));
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("ATTACHMENT_DUPLICATE");
        assertThat(failure.status().value()).isEqualTo(409);
        assertThat(attachments.read(task, "app.log", 0, 10).content()).isEqualTo("a");
    }

    @Test void pathTraversalControlCharactersAndOverlongNamesAreRejected() {
        for (String filename : java.util.List.of("../etc/passwd", "dir/app.log", "dir\\app.log",
                "nul\u0000name", "line\nbreak", "x".repeat(241), " ")) {
            var failure = rejected(filename, "text/plain", "a".getBytes(StandardCharsets.UTF_8));
            assertThat(failure).as(filename).isNotNull();
            assertThat(failure.code()).as(filename).isEqualTo("ATTACHMENT_FILENAME_INVALID");
            assertThat(failure.status().value()).isEqualTo(400);
        }
        assertThat(attachments.list(task)).isEmpty();
    }

    @Test void malformedUtf8IsRejectedInsteadOfStoredWithReplacementCharacters() {
        var failure = rejected("bad.log", "text/plain", new byte[] {(byte) 0xC3, (byte) 0x28});
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("ATTACHMENT_ENCODING_INVALID");
        assertThat(failure.status().value()).isEqualTo(400);
        assertThat(attachments.list(task)).isEmpty();
    }

    @Test void terminalTasksCannotReceiveNewAttachments() {
        db.update("UPDATE diagnosis_task SET status='COMPLETED' WHERE id=?", task);
        var failure = rejected("late.log", "text/plain", "a".getBytes(StandardCharsets.UTF_8));
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("ATTACHMENT_TASK_CLOSED");
        assertThat(failure.status().value()).isEqualTo(409);
        assertThat(attachments.list(task)).isEmpty();
    }

    @Test void attachmentsAreRedactedAtIngestSoEveryReadPathIsSafe() {
        attachments.upload(task, "config.env", "text/plain",
                "password=hunter2\nredis://user:pass@cache:6379\n".getBytes(StandardCharsets.UTF_8), "admin");
        var content = attachments.read(task, "config.env", 0, 1000).content();
        assertThat(content).doesNotContain("hunter2", "user:pass").contains("[REDACTED]");
    }

    @Test void perTaskAttachmentCountIsBounded() {
        for (int index = 0; index < AttachmentService.MAX_ATTACHMENTS_PER_TASK; index++)
            attachments.upload(task, "file-" + index + ".log", "text/plain",
                    "x".getBytes(StandardCharsets.UTF_8), "admin");
        var failure = rejected("one-too-many.log", "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("ATTACHMENT_LIMIT");
        assertThat(failure.status().value()).isEqualTo(409);
        assertThat(attachments.list(task)).hasSize(AttachmentService.MAX_ATTACHMENTS_PER_TASK);
    }
}
