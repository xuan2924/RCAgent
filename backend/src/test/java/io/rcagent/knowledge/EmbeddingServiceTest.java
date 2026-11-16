package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmbeddingServiceTest {
    final EmbeddingMapper mapper=mock(EmbeddingMapper.class);
    final EmbeddingProvider provider=mock(EmbeddingProvider.class);
    final EmbeddingService service=new EmbeddingService(mapper,provider);
    final KnowledgeService keyword=mock(KnowledgeService.class);
    final VectorKnowledgeSearch search=new VectorKnowledgeSearch(keyword,mapper,provider,service);
    final EmbeddingSettings settings=new EmbeddingSettings(1,true,"test-embedding",2,0.2,"provider");
    final EmbeddingMapper.Job job=new EmbeddingMapper.Job(UUID.randomUUID(),3,1,"title","content","source");
    @BeforeEach void setup() {
        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(true);
        when(provider.identity()).thenReturn("provider");
        when(mapper.counts(1)).thenReturn(new EmbeddingMapper.Counts(0,0,0,0));
    }
    @Test void unconfiguredModeUsesTheUnchangedKeywordContract() {
        when(mapper.settings()).thenReturn(new EmbeddingSettings(1,false,"test",2,0.2,""));
        var result=new KnowledgeSearch.Result("KEYWORD_SUBSTRING","q",List.of(),false);
        when(keyword.search("q",3)).thenReturn(result);
        assertThat(search.search("q",3)).isSameAs(result);
        verifyNoInteractions(provider);
    }
    @Test void emptyVectorLibraryDoesNotCallTheModel() {
        assertThat(search.search("query",3).matches()).isEmpty();
        verify(provider,never()).embed(any(),any());
    }
    @Test void movingAllVectorsToANewGenerationCannotMasqueradeAsEmptyLibrary() {
        when(mapper.settings()).thenReturn(settings,new EmbeddingSettings(2,true,"next",2,0.2,"provider"));
        when(mapper.counts(1)).thenReturn(new EmbeddingMapper.Counts(0,0,0,0));
        assertThatThrownBy(() -> search.search("q",3)).isInstanceOf(BusinessException.class)
            .extracting("code").isEqualTo("EMBEDDING_CONFIGURATION_CONFLICT");
        verify(provider,never()).embed(any(),any());
        verify(mapper,never()).nearest(anyLong(),anyString(),anyDouble(),anyInt());
    }
    @Test void pendingOrFailedIndexIsNotSilentlyReportedAsEmpty() {
        for(var counts:List.of(new EmbeddingMapper.Counts(1,0,0,0),new EmbeddingMapper.Counts(0,1,1,0),new EmbeddingMapper.Counts(0,0,1,1))) {
            when(mapper.counts(1)).thenReturn(counts);
            assertThatThrownBy(() -> search.search("q",3)).isInstanceOf(BusinessException.class).extracting("code").isEqualTo("KNOWLEDGE_INDEX_NOT_READY");
        }
        verify(provider,never()).embed(any(),any());
        verifyNoInteractions(keyword);
    }
    @Test void wrongDimensionNonfiniteAndZeroVectorsNeverPublish() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        for(float[] invalid:List.of(new float[]{1},new float[]{Float.NaN,1},new float[]{Float.POSITIVE_INFINITY,1},new float[]{0,0})) {
            when(provider.embed(any(),any())).thenReturn(invalid);
            assertThatThrownBy(() -> service.indexNext(1,true,"admin")).isInstanceOf(BusinessException.class);
        }
        verify(mapper,times(4)).fail(eq(job),any());
        verify(mapper,never()).complete(any(),any(),any());
    }
    @Test void successUsesExactEntryAndConfigurationVersionsButStaleMutationCannotPublish() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(provider.embed(settings,"title\ncontent\nsource")).thenReturn(new float[]{1,0});
        when(mapper.complete(eq(job),any(),eq("[1.0,0.0]"))).thenReturn(1,0);
        assertThat(service.indexNext(1,true,"admin").state()).isEqualTo("READY");
        assertThat(service.indexNext(1,true,"admin").state()).isEqualTo("STALE");
    }
    @Test void failedProviderDoesNotLeakItsMessageOrPretendToSucceed() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(provider.embed(any(),any())).thenThrow(new IllegalStateException("provider-secret"));
        assertThatThrownBy(() -> service.indexNext(1,true,"admin")).hasMessageNotContaining("provider-secret").hasNoCause();
        verify(mapper).fail(eq(job),any());
    }
    @Test void configurationRequiresConsentAndInvalidatesEveryOldVector() {
        var input=new EmbeddingService.Update(1,true,"new-model",3,0.4,false);
        assertThatThrownBy(() -> service.configure(input,"admin")).isInstanceOf(BusinessException.class);
        verify(mapper,never()).configure(any(),any());
        when(mapper.configure(any(),eq("admin"))).thenReturn(1);
        service.configure(new EmbeddingService.Update(1,true,"new-model",3,0.4,true),"admin");
        verify(mapper).invalidateAll(2);
        verify(mapper).audit(2,"CONFIGURE_REINDEX","admin");
    }
    @Test void providerSpaceChangesRequireExplicitReindexAndCannotMixSpaces() {
        when(provider.identity()).thenReturn("changed");
        assertThatThrownBy(() -> search.search("q",3)).isInstanceOf(BusinessException.class)
            .extracting("code").isEqualTo("EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED");
        verify(provider,never()).embed(any(),any());
    }
    @Test void generationChangeDuringSearchRejectsResults() {
        when(mapper.counts(1)).thenReturn(new EmbeddingMapper.Counts(0,0,1,0));
        when(provider.embed(any(),any())).thenReturn(new float[]{1,0});
        when(mapper.nearest(anyLong(),anyString(),anyDouble(),anyInt())).thenReturn(List.of());
        when(mapper.settings()).thenReturn(settings,settings,new EmbeddingSettings(2,true,"next",2,0.2,"provider"));
        assertThatThrownBy(() -> search.search("q",3)).isInstanceOf(BusinessException.class)
            .extracting("code").isEqualTo("EMBEDDING_CONFIGURATION_CONFLICT");
    }
    @Test void updatedOrDeletedEntryDiscardsInFlightEmbeddingWithCasSubstitute() {
        var currentVersion=new java.util.concurrent.atomic.AtomicReference<Long>(3L);
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(mapper.complete(eq(job),any(),any())).thenAnswer(call -> Objects.equals(currentVersion.get(),job.entryVersion()) ? 1 : 0);
        for(Long mutation:Arrays.asList(4L,null)) {
            currentVersion.set(3L);
            when(provider.embed(any(),any())).thenAnswer(call -> { currentVersion.set(mutation); return new float[]{1,0}; });
            assertThat(service.indexNext(1,true,"admin").state()).isEqualTo("STALE");
        }
    }
    @Test void vectorMatchesRetainSourceVersionScoreSemanticsAndHasMore() {
        when(mapper.counts(1)).thenReturn(new EmbeddingMapper.Counts(0,0,2,0));
        when(provider.embed(settings,"q")).thenReturn(new float[]{1,0});
        var row=new EmbeddingMapper.Scored(UUID.randomUUID(),"manual","checks","runbook",2,null,null,"admin","admin",
            java.time.Instant.EPOCH,java.time.Instant.EPOCH,0.8);
        when(mapper.nearest(1,"[1.0,0.0]",0.2,2)).thenReturn(List.of(row,row));
        var result=search.search("q",1);
        assertThat(result.mode()).isEqualTo("VECTOR_COSINE");
        assertThat(result.hasMore()).isTrue();
        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().getFirst().entry().source()).isEqualTo("runbook");
        assertThat(result.matches().getFirst().entry().version()).isEqualTo(2);
        assertThat(result.matches().getFirst().score()).isEqualTo(0.8);
        assertThat(result.matches().getFirst().scoreMeaning()).contains("不是诊断置信度");
        verifyNoInteractions(keyword);
    }
    @Test void magnitudeIsNormalizedWithoutOverflowOrUnderflow() {
        assertThat(EmbeddingService.vector(new float[]{Float.MAX_VALUE,0},2)).isEqualTo("[1.0,0.0]");
        assertThat(EmbeddingService.vector(new float[]{Float.MIN_VALUE,0},2)).isEqualTo("[1.0,0.0]");
    }
}
