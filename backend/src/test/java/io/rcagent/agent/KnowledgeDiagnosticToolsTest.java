package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.KnowledgeDiagnosticTools;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.knowledge.*;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class KnowledgeDiagnosticToolsTest {
    @Test
    void emptyKnowledgeIsExplicitAndNeverBecomesObservationEvidence() {
        KnowledgeSearch search =
                (query, limit) ->
                        new KnowledgeSearch.Result("KEYWORD_SUBSTRING", query, List.of(), false);
        var tool = new KnowledgeDiagnosticTools(search, new ObjectMapper());
        var result =
                tool.execute(
                        null,
                        new DiagnosticModel.Call(
                                "1", "search_knowledge", "{\"query\":\"timeout\"}"),
                        () -> {});
        assertThat(result.content()).contains("\"matches\":[]", "KEYWORD_SUBSTRING", "空库不代表没有故障");
        assertThat(result.hasObservations()).isFalse();
        assertThat(result.services()).isEmpty();
    }

    @Test
    void boundedKnowledgeViewPreservesSourceVersionAndHonestMatchMetadata() {
        UUID id = UUID.randomUUID();
        var entry =
                new KnowledgeEntry(
                        id,
                        "manual",
                        "x".repeat(1800),
                        "runbook v2",
                        2,
                        null,
                        null,
                        "admin",
                        "admin",
                        Instant.EPOCH,
                        Instant.EPOCH);
        KnowledgeSearch search =
                (query, limit) ->
                        new KnowledgeSearch.Result(
                                "KEYWORD_SUBSTRING",
                                query,
                                List.of(new KnowledgeSearch.Match(entry, null, "not confidence")),
                                false);
        var result =
                new KnowledgeDiagnosticTools(search, new ObjectMapper())
                        .execute(
                                null,
                                new DiagnosticModel.Call(
                                        "1",
                                        "search_knowledge",
                                        "{\"query\":\"timeout\",\"limit\":1}"),
                                () -> {});
        assertThat(result.content())
                .contains(
                        id.toString(),
                        "\"version\":2",
                        "runbook v2",
                        "\"agentViewTruncated\":true",
                        "\"score\":null");
        assertThat(result.content()).doesNotContain("x".repeat(1501));
        assertThat(result.hasObservations()).isFalse();
    }
}
