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
    final org.springframework.data.redis.core.StringRedisTemplate redis=mock(org.springframework.data.redis.core.StringRedisTemplate.class);
    final org.springframework.transaction.PlatformTransactionManager transactionManager=mock(org.springframework.transaction.PlatformTransactionManager.class);
    final EmbeddingService service=new EmbeddingService(mapper,provider,new RedisEmbeddingCoordination(redis),transactionManager);
    final KnowledgeService keyword=mock(KnowledgeService.class);
    final VectorKnowledgeSearch search=new VectorKnowledgeSearch(keyword,mapper,provider,service);
    final EmbeddingSettings settings=new EmbeddingSettings(1,true,"test-embedding",2,0.2,"provider");
    final EmbeddingMapper.Job job=new EmbeddingMapper.Job(UUID.randomUUID(),3,1,"title","content","source");
    @BeforeEach void setup() {
        when(mapper.finishRequest(any(),anyString(),any())).thenReturn(1);
        when(mapper.fail(any(),any())).thenReturn(1);
        when(transactionManager.getTransaction(any())).thenAnswer(call -> new org.springframework.transaction.support.SimpleTransactionStatus());
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class),anyList(),anyString())).thenReturn(1L);
        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(true);
        when(provider.identity()).thenReturn("provider");
        when(mapper.counts(1)).thenReturn(new EmbeddingMapper.Counts(0,0,0,0));
    }
    @Test void expiredRequestFenceRollsBackReadyStaleAndFailurePublicationWithoutSecondFinalization() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(mapper.finishRequest(any(),anyString(),any())).thenReturn(0);
        for(String outcome:List.of("READY","STALE","FAILED")) {
            clearInvocations(transactionManager,mapper);
            when(mapper.complete(any(),any(),any())).thenReturn(outcome.equals("READY") ? 1 : 0);
            if(outcome.equals("FAILED")) when(provider.embed(any(),any())).thenThrow(new IllegalStateException("synthetic"));
            else when(provider.embed(any(),any())).thenReturn(new float[]{1,0});
            assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID()))
                .extracting("code").isEqualTo("EMBEDDING_RETRY_REQUIRED");
            verify(transactionManager,times(1)).rollback(any());
            verify(transactionManager,times(1)).commit(any()); // Admission only.
            verify(mapper,times(1)).finishRequest(any(),eq(outcome),eq(job.entryId()));
        }
    }
    @Test void leaseLostWhileWaitingForRequestCompletionRollsBackUncertainResult() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(provider.embed(any(),any())).thenReturn(new float[]{1,0});
        doReturn(1L,1L,0L,1L).when(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class),anyList(),anyString());
        // Boundary substitute for a request-row lock wait crossing its earlier lease deadline.
        when(mapper.finishRequest(any(),eq("RETRY_REQUIRED"),any())).thenReturn(0);
        assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID()))
            .extracting("code").isEqualTo("EMBEDDING_RETRY_REQUIRED");
        verify(transactionManager).rollback(any());
        verify(mapper,times(1)).fail(eq(job),any());
        verify(mapper,times(1)).finishRequest(any(),eq("RETRY_REQUIRED"),any());
    }
    @Test void noPendingAlsoRequiresDurableRequestCompletion() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.empty());
        when(mapper.finishRequest(any(),eq("NO_PENDING"),isNull())).thenReturn(0);
        assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID()))
            .extracting("code").isEqualTo("EMBEDDING_RETRY_REQUIRED");
        verify(transactionManager).rollback(any());
        verify(transactionManager,never()).commit(any());
        verify(provider,never()).embed(any(),any());
    }
    @Test void failedVectorFenceRecordsStaleRatherThanPretendingToMarkFailure() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(mapper.fail(any(),any())).thenReturn(0);
        when(provider.embed(any(),any())).thenThrow(new IllegalStateException("synthetic"));
        assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID()))
            .extracting("code").isEqualTo("EMBEDDING_GENERATION_FAILED");
        verify(mapper).finishRequest(any(),eq("STALE"),eq(job.entryId()));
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
    @Test void completedRequestIsSavedAndReplayedWithoutClaimingAnotherEntry() {
        UUID id=UUID.randomUUID();
        var saved=new java.util.concurrent.atomic.AtomicReference<EmbeddingMapper.Request>();
        when(mapper.request(id)).thenAnswer(call -> Optional.ofNullable(saved.get()));
        doAnswer(call -> { saved.set(new EmbeddingMapper.Request(id,1,"PROCESSING",null,false)); return null; })
            .when(mapper).insertRequest(id,1);
        when(mapper.finishRequest(eq(id),anyString(),any())).thenAnswer(call -> {
            saved.set(new EmbeddingMapper.Request(id,1,call.getArgument(1),call.getArgument(2),false)); return 1;
        });
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(mapper.complete(eq(job),any(),any())).thenReturn(1);
        when(provider.embed(any(),any())).thenAnswer(call -> {
            assertThat(service.indexNext(1,true,"admin",id).state()).isEqualTo("PROCESSING");
            return new float[]{1,0};
        });
        assertThat(service.indexNext(1,true,"admin",id).state()).isEqualTo("READY");
        assertThat(service.indexNext(1,true,"admin",id).state()).isEqualTo("READY");
        verify(mapper,times(1)).claim(eq(1L),any());
        verify(provider,times(1)).embed(any(),any());
    }
    @Test void explicitRecoveryNeverStartsPaidCallsAndLiveWorkCannotBeRecovered() {
        when(mapper.activeRequest()).thenReturn(Optional.of(new EmbeddingMapper.Request(UUID.randomUUID(),1,"PROCESSING",null,false)));
        assertThat(service.status().executionState()).isEqualTo("PROCESSING");
        assertThatThrownBy(() -> service.retryFailed(1,true,"admin")).extracting("code").isEqualTo("EMBEDDING_BUSY");
        when(mapper.activeRequest()).thenReturn(Optional.of(new EmbeddingMapper.Request(UUID.randomUUID(),1,"PROCESSING",null,true)));
        assertThat(service.status().executionState()).isEqualTo("RETRY_REQUIRED");
        service.retryFailed(1,true,"admin");
        verify(mapper).recoverRequests();
        verify(mapper).retry(1);
        verify(provider,never()).embed(any(),any());
    }
    @Test void interruptionDoesNotPublishAndRecoveryCannotBypassAnAliveLocalCall() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(provider.embed(any(),any())).thenAnswer(call -> {
            assertThatThrownBy(() -> service.retryFailed(1,true,"admin")).extracting("code").isEqualTo("EMBEDDING_BUSY");
            Thread.currentThread().interrupt();
            return new float[]{1,0};
        });
        try { assertThat(service.indexNext(1,true,"admin",UUID.randomUUID()).state()).isEqualTo("RETRY_REQUIRED"); }
        finally { Thread.interrupted(); }
        verify(mapper,never()).complete(any(),any(),any());
    }
    @Test void aLostResponseReplaysTheDurableResultEvenAfterProcessRestartWithoutAdvancingTheQueue() {
        UUID requestId=UUID.randomUUID();
        when(mapper.request(requestId)).thenReturn(Optional.of(new EmbeddingMapper.Request(requestId,1,"READY",job.entryId(),false)));
        assertThat(service.indexNext(1,true,"admin",requestId)).isEqualTo(new EmbeddingService.IndexResult("READY",job.entryId()));
        var restarted=new EmbeddingService(mapper,provider,new RedisEmbeddingCoordination(redis),mock(org.springframework.transaction.PlatformTransactionManager.class));
        assertThat(restarted.indexNext(1,true,"admin",requestId).state()).isEqualTo("READY");
        verify(provider,never()).embed(any(),any());
        verifyNoInteractions(redis);
        assertThatThrownBy(() -> restarted.indexNext(2,true,"admin",requestId)).extracting("code").isEqualTo("EMBEDDING_REQUEST_CONFLICT");
    }
    @Test void expiredDurableWorkBlocksAnotherPaidCallEvenWhenRedisLockCanBeAcquired() {
        when(mapper.activeRequest()).thenReturn(Optional.of(new EmbeddingMapper.Request(UUID.randomUUID(),1,"PROCESSING",job.entryId(),true)));
        assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID()))
            .extracting("code").isEqualTo("EMBEDDING_RETRY_REQUIRED");
        verify(provider,never()).embed(any(),any());
    }
    @Test void redisOutageRefusesNewModelCallsAndLostOwnershipDiscardsLateResults() {
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class),anyList(),anyString()))
            .thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("private-host"));
        assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID()))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("EMBEDDING_COORDINATION_UNAVAILABLE");
        verify(provider,never()).embed(any(),any());
        doReturn(1L,1L,0L,1L).when(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class),anyList(),anyString());
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(provider.embed(any(),any())).thenReturn(new float[]{1,0});
        assertThat(service.indexNext(1,true,"admin",UUID.randomUUID()).state()).isEqualTo("RETRY_REQUIRED");
        verify(mapper,never()).complete(any(),any(),any());
    }
    @Test void anotherTabCannotStartASecondPaidCallWhileTheFirstCallIsAlive() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        var first=new java.util.concurrent.atomic.AtomicBoolean(true);
        when(provider.embed(any(),any())).thenAnswer(call -> {
            if(first.getAndSet(false)) assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID()))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("EMBEDDING_BUSY");
            return new float[]{1,0};
        });
        service.indexNext(1,true,"admin",UUID.randomUUID());
        verify(provider,times(1)).embed(any(),any());
    }
    @Test void wrongDimensionNonfiniteAndZeroVectorsNeverPublish() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        for(float[] invalid:List.of(new float[]{1},new float[]{Float.NaN,1},new float[]{Float.POSITIVE_INFINITY,1},new float[]{0,0})) {
            when(provider.embed(any(),any())).thenReturn(invalid);
            assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID())).isInstanceOf(BusinessException.class);
        }
        verify(mapper,times(4)).fail(eq(job),any());
        verify(mapper,never()).complete(any(),any(),any());
    }
    @Test void successUsesExactEntryAndConfigurationVersionsButStaleMutationCannotPublish() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(provider.embed(settings,"title\ncontent\nsource")).thenReturn(new float[]{1,0});
        when(mapper.complete(eq(job),any(),eq("[1.0,0.0]"))).thenReturn(1,0);
        assertThat(service.indexNext(1,true,"admin",UUID.randomUUID()).state()).isEqualTo("READY");
        assertThat(service.indexNext(1,true,"admin",UUID.randomUUID()).state()).isEqualTo("STALE");
    }
    @Test void failedProviderDoesNotLeakItsMessageOrPretendToSucceed() {
        when(mapper.claim(eq(1L),any())).thenReturn(Optional.of(job));
        when(provider.embed(any(),any())).thenThrow(new IllegalStateException("provider-secret"));
        assertThatThrownBy(() -> service.indexNext(1,true,"admin",UUID.randomUUID())).hasMessageNotContaining("provider-secret").hasNoCause();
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
            assertThat(service.indexNext(1,true,"admin",UUID.randomUUID()).state()).isEqualTo("STALE");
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
