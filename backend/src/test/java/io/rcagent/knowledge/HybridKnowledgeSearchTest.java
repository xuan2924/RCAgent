package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class HybridKnowledgeSearchTest {
    final KnowledgeMapper knowledge = mock(KnowledgeMapper.class);
    final EmbeddingMapper mapper = mock(EmbeddingMapper.class);
    final EmbeddingProvider provider = mock(EmbeddingProvider.class);
    final EmbeddingConfigurationService configuration = mock(EmbeddingConfigurationService.class);
    final HybridKnowledgeSearch search = new HybridKnowledgeSearch(knowledge, mapper, provider, configuration);
    final EmbeddingSettings settings = new EmbeddingSettings(1, true, "test", 1536, 0.2, "provider");
    final UUID firstEntry = new UUID(0, 1);
    final UUID secondEntry = new UUID(0, 2);
    final UUID firstChunk = new UUID(1, 1);
    final UUID secondChunk = new UUID(1, 2);
    final UUID thirdChunk = new UUID(1, 3);
    final UUID otherChunk = new UUID(1, 4);

    static float[] vector(int index) {
        float[] values = new float[1536];
        values[index] = 1;
        return values;
    }
    static String literal(int index) { return EmbeddingVector.literal(vector(index), 1536); }
    KnowledgeMapper.Row entry(UUID id, long version) {
        return new KnowledgeMapper.Row(id, "pool manual", "E_CONN_RESET", "runbook", version, null, null, "admin", "admin", Instant.EPOCH, Instant.EPOCH);
    }
    KnowledgeMapper.ChunkRow chunk(UUID id, UUID entryId, int index) {
        return new KnowledgeMapper.ChunkRow(id, entryId, 1, index, "连接池手册 > 排查", "第" + index + "段连接池等待超时", "pool manual", "runbook", null, null);
    }
    EmbeddingMapper.Scored scored(UUID chunkId, UUID entryId, int index, double score) {
        return new EmbeddingMapper.Scored(chunkId, entryId, 1, index, "连接池手册 > 排查", "第" + index + "段连接池等待超时", score);
    }
    @BeforeEach void setup() {
        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(true);
        when(provider.identity()).thenReturn("provider");
        when(provider.embedQuery(any(), any())).thenReturn(vector(0));
        when(configuration.counts(anyLong())).thenReturn(new EmbeddingConfigurationService.EmbeddingCounts(1, 1, 0));
        when(knowledge.lexicalChunks(anyList())).thenReturn(List.of(chunk(firstChunk, firstEntry, 0)));
        when(knowledge.findAll(anyList())).thenReturn(List.of(entry(firstEntry, 1), entry(secondEntry, 1)));
    }
    @Test void rejectsBlankQueryAndOutOfRangeLimitsAsBadRequests() {
        assertInvalid(() -> search.search("  ", 3));
        assertInvalid(() -> search.search("query", 0));
        assertInvalid(() -> search.search("query", 6));
    }
    private void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatExceptionOfType(BusinessException.class).isThrownBy(call).satisfies(error -> {
            assertThat(error.status()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(error.code()).isEqualTo("KNOWLEDGE_INPUT_INVALID");
        });
    }
    @Test void spaceFreeChineseQueriesExpandToBigramPatterns() {
        search.search("连接池耗尽", 3);
        verify(knowledge).lexicalChunks(argThat(patterns ->
                patterns.contains("%连接池耗尽%") && patterns.contains("%连接%")
                        && patterns.contains("%接池%") && patterns.contains("%耗尽%")));
    }
    @Test void lexicalQueryUsesAtMostSixDistinctPatternsForSpaceSeparatedEnglish() {
        search.search(" pool  E_CONN_RESET pool one two three four five ", 3);
        verify(knowledge).lexicalChunks(List.of("%pool%", "%e\\_conn\\_reset%", "%one%", "%two%", "%three%", "%four%"));
    }
    @Test void emptyLibraryFallsBackWithoutInventingMatches() {
        when(configuration.counts(1)).thenReturn(new EmbeddingConfigurationService.EmbeddingCounts(0, 0, 0));
        when(knowledge.lexicalChunks(anyList())).thenReturn(List.of());
        var result = search.search("连接池", 3);
        assertThat(result.mode()).isEqualTo("KEYWORD");
        assertThat(result.degradedReason()).isEqualTo("KNOWLEDGE_INDEX_NOT_READY");
        assertThat(result.matches()).isEmpty();
        assertThat(result.hasMore()).isFalse();
    }
    @Test void allPendingAndPartialLibrariesStillRecallLexicalChunks() {
        for (var counts : List.of(new EmbeddingConfigurationService.EmbeddingCounts(2, 0, 2), new EmbeddingConfigurationService.EmbeddingCounts(3, 1, 2))) {
            when(configuration.counts(1)).thenReturn(counts);
            var result = search.search("pool E_CONN_RESET", 3);
            assertThat(result.matches()).hasSize(1);
            var match = result.matches().getFirst();
            assertThat(match.entry().source()).isEqualTo("runbook");
            assertThat(match.chunk().headingPath()).contains("排查");
            assertThat(match.scoreMeaning()).contains("不是余弦相似度、诊断置信度");
            assertThat(result.indexCoverage()).isEqualTo("PARTIAL");
            verify(knowledge, atLeastOnce()).lexicalChunks(List.of("%pool%", "%e\\_conn\\_reset%"));
        }
    }
    @Test void unconfiguredChangedSpaceAndUnsupportedDimensionDegradeWithoutCallingProvider() {
        when(provider.configured()).thenReturn(false);
        assertThat(search.search("pool", 3).degradedReason()).isEqualTo("EMBEDDING_NOT_CONFIGURED");
        when(provider.configured()).thenReturn(true);
        when(mapper.settings()).thenReturn(new EmbeddingSettings(1, true, "test", 2048, 0.2, "provider"));
        assertThat(search.search("pool", 3).degradedReason()).isEqualTo("EMBEDDING_DIMENSION_MISMATCH");
        when(mapper.settings()).thenReturn(settings);
        when(provider.identity()).thenReturn("different");
        assertThat(search.search("pool", 3).degradedReason()).isEqualTo("EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED");
        verify(provider, never()).embedQuery(any(), any());
    }
    @Test void timeoutBusyAndDimensionMismatchDegradeButCancellationAndDatabaseFailuresPropagate() {
        for (String code : List.of("EMBEDDING_QUERY_TIMEOUT", "EMBEDDING_BUSY", "EMBEDDING_DIMENSION_MISMATCH")) {
            doThrow(new BusinessException(code, "sanitized", HttpStatus.BAD_GATEWAY)).when(provider).embedQuery(any(), any());
            var result = search.search("pool", 3);
            assertThat(result.mode()).isEqualTo("KEYWORD");
            assertThat(result.degradedReason()).isEqualTo(code);
            assertThat(result.matches()).hasSize(1);
        }
        doThrow(new BusinessException("AGENT_LEASE_LOST", "lease", HttpStatus.CONFLICT)).when(provider).embedQuery(any(), any());
        assertThatThrownBy(() -> search.search("pool", 3)).extracting("code").isEqualTo("AGENT_LEASE_LOST");
        doReturn(vector(0)).when(provider).embedQuery(any(), any());
        when(mapper.nearest1536(anyLong(), anyString(), anyDouble(), anyInt()))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("database"));
        assertThatThrownBy(() -> search.search("pool", 3)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void repeatedHotQueriesReuseTheCachedQueryVectorUntilTheSpaceChanges() {
        search.search("pool", 3);
        search.search("pool", 3);
        verify(provider, times(1)).embedQuery(settings, "pool");
        when(mapper.settings()).thenReturn(new EmbeddingSettings(2, true, "test", 1536, 0.2, "provider"));
        when(configuration.counts(2)).thenReturn(new EmbeddingConfigurationService.EmbeddingCounts(1, 1, 0));
        search.search("pool", 3);
        verify(provider, times(2)).embedQuery(any(), eq("pool"));
    }
    @Test void hybridFiltersMinimumBeforeFusionAndCapsChunksPerEntry() {
        when(knowledge.lexicalChunks(anyList())).thenReturn(List.of(
                chunk(firstChunk, firstEntry, 0), chunk(secondChunk, firstEntry, 1),
                chunk(thirdChunk, firstEntry, 2), chunk(otherChunk, secondEntry, 0)));
        when(mapper.nearest1536(1, literal(0), 0.2, 20)).thenReturn(List.of(
                scored(thirdChunk, firstEntry, 2, 0.9),
                scored(firstChunk, firstEntry, 0, 0.1),
                scored(otherChunk, secondEntry, 0, 0.8)));
        var result = search.search("pool", 5);
        assertThat(result.mode()).isEqualTo("HYBRID_RRF");
        assertThat(result.matches()).extracting(match -> match.chunk().id())
                .containsAnyOf(firstChunk, otherChunk);
        assertThat(result.matches().stream()
                .filter(match -> match.entry().id().equals(firstEntry)).count())
                .isLessThanOrEqualTo(HybridKnowledgeSearch.MAX_CHUNKS_PER_ENTRY);
        verify(knowledge).findAll(List.of(firstEntry, secondEntry));
        verify(provider, never()).embed(any(), any());
    }
    @Test void updatedOrDeletedFinalEntriesCannotBeReturnedUnderOldChunkVersions() {
        when(mapper.nearest1536(anyLong(), anyString(), anyDouble(), anyInt()))
                .thenReturn(List.of(scored(otherChunk, secondEntry, 0, 0.9)));
        when(knowledge.findAll(anyList())).thenReturn(List.of(entry(firstEntry, 2)));
        assertThat(search.search("pool", 3).matches()).isEmpty();
    }
    @Test void configurationChangeDiscardsVectorCandidatesAndReturnsExplicitFallback() {
        when(mapper.settings()).thenReturn(settings, new EmbeddingSettings(2, true, "next", 1536, 0.2, "provider"));
        when(configuration.counts(2)).thenReturn(new EmbeddingConfigurationService.EmbeddingCounts(1, 1, 0));
        when(mapper.nearest1536(anyLong(), anyString(), anyDouble(), anyInt()))
            .thenReturn(List.of(scored(otherChunk, secondEntry, 0, 0.9)));
        var result = search.search("pool", 3);
        assertThat(result.degradedReason()).isEqualTo("EMBEDDING_CONFIGURATION_CHANGED");
        assertThat(result.matches()).extracting(match -> match.chunk().id()).containsExactly(firstChunk);
    }
    @Test void fusionDeduplicatesChunksAndHasStableTies() {
        var a = new UUID(2, 1);
        var b = new UUID(2, 2);
        var fused = HybridKnowledgeSearch.fuse(List.of(a, a, b), List.of(b, a));
        assertThat(fused).extracting(HybridKnowledgeSearch.Ranked::chunkId).containsExactly(a, b);
        assertThat(fused.getFirst().score()).isEqualTo(1.0 / 61 + 1.0 / 62);
        assertThat(HybridKnowledgeSearch.fuse(List.of(), List.of())).isEmpty();
    }
    @Test void indexStatusCountsAreCachedForFifteenSecondsInsteadOfEveryQuery() {
        search.search("pool", 3);
        search.search("pool", 3);
        verify(configuration, times(1)).counts(1);
    }
}
