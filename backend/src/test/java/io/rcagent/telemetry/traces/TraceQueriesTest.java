package io.rcagent.telemetry.traces;

import io.rcagent.telemetry.signals.ServiceTopology;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TraceQueriesTest {
    private static final String TRACE="00000000000000000000000000000001";
    private static final Instant START=Instant.parse("2026-01-01T00:00:00Z");
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    private final SpanStore store=mock(SpanStore.class);
    @AfterEach void close() { validators.close(); }
    @Test void requiredTraceIdRejectsAbsentAndNonCanonicalValues() {
        for (String id : Arrays.asList(null, "", "00000000000000000000000000000000", "ABCDEF0123456789ABCDEF0123456789AB", "abc", "g123456789abcdef0123456789abcdef"))
            assertThatThrownBy(() -> queries().trace(new TraceWindow(id, START, START.plusSeconds(60))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void reconstructsOutOfOrderSpansWithoutClaimingSamplingCompleteness() {
        var root=span(1,null,0,100,SpanStatus.OK); var child=span(2,id(1),10,80,SpanStatus.ERROR);
        when(store.trace(any())).thenReturn(List.of(child,root,child));
        var result=queries().trace(window());
        assertThat(result.nodes()).extracting(n -> n.span().spanId()).containsExactly(id(1),id(2));
        assertThat(result.nodes().get(1).depth()).isEqualTo(1);
        assertThat(result.nodes().get(1).offsetMillis()).isEqualTo(10);
        assertThat(result.nodes().get(1).durationMillis()).isEqualTo(70);
        assertThat(result.nodes().get(1).span().status()).isEqualTo(SpanStatus.ERROR);
        assertThat(result.completeness()).isEqualTo("UNKNOWN");
        assertThat(result.warnings()).isEmpty();
    }
    @Test void shuffledDuplicateInputsMatchTheCanonicalTree() {
        var tree=new ArrayList<TraceSpan>();
        for(int i=1;i<=31;i++) tree.add(span(i,i==1?null:id(i/2),i,100-i,SpanStatus.OK));
        var expected=TraceAssembly.assemble(window(),tree);
        assertThat(expected.nodes()).hasSize(31);
        for(var node:expected.nodes()) {
            int i=Integer.parseInt(node.span().spanId(),16);
            assertThat(node.depth()).isEqualTo(31-Integer.numberOfLeadingZeros(i));
        }
        for(int copies:List.of(1,2,4)) for(int seed=0;seed<8;seed++) {
            var rows=new ArrayList<TraceSpan>();
            for(int copy=0;copy<copies;copy++) rows.addAll(tree);
            Collections.shuffle(rows,new Random(seed));
            assertThat(TraceAssembly.assemble(window(),rows)).as("copies=%s seed=%s",copies,seed).isEqualTo(expected);
        }
    }
    @Test void identifiesMissingParentsAndCyclesWithoutInventingEdges() {
        when(store.trace(any())).thenReturn(List.of(span(1,id(2),0,100,SpanStatus.OK),span(2,id(1),10,80,SpanStatus.OK),span(3,id(4),0,0,SpanStatus.OK)));
        var result=queries().trace(window());
        assertThat(result.missingParentIds()).containsExactly(id(4));
        assertThat(result.nodes()).hasSize(3).allMatch(node -> node.depth()==0);
        assertThat(result.warnings()).contains("CYCLE","MISSING_PARENT");
        assertThat(result.completeness()).isEqualTo("INCOMPLETE");
    }
    @Test void conflictingIdsRemainVisibleButCannotBeUsedAsCertainParents() {
        when(store.trace(any())).thenReturn(List.of(span(1,null,0,100,SpanStatus.OK),span(1,null,0,101,SpanStatus.ERROR),span(2,id(1),10,80,SpanStatus.OK)));
        var result=queries().trace(window());
        assertThat(result.warnings()).contains("CONFLICTING_SPAN_ID","AMBIGUOUS_PARENT");
        assertThat(result.nodes().getFirst().conflictingVariants()).hasSize(1);
        assertThat(result.nodes()).allMatch(node -> node.depth()==0);
    }
    @Test void missingParentsAreReportedAcrossConflictingVersionsWithoutConnectingThem() {
        when(store.trace(any())).thenReturn(List.of(span(1,null,0,100,SpanStatus.OK),span(1,id(9),1,101,SpanStatus.ERROR)));
        var result=queries().trace(window());
        assertThat(result.missingParentIds()).containsExactly(id(9));
        assertThat(result.warnings()).contains("CONFLICTING_SPAN_ID","MISSING_PARENT");
        assertThat(result.nodes().getFirst().warnings()).contains("MISSING_PARENT");
        assertThat(result.nodes().getFirst().depth()).isZero();
    }
    @Test void emptyDataIsNotASuccessfulHealthCheck() {
        when(store.trace(any())).thenReturn(List.of());
        assertThat(queries().trace(window()).state()).isEqualTo("NO_DATA");
    }
    @Test void deepOrTruncatedTracesStayBoundedWithoutRecursiveTraversal() {
        var spans=new ArrayList<TraceSpan>();
        for (int i=1;i<=1001;i++) spans.add(span(i,i==1?null:id(i-1),0,1,SpanStatus.OK));
        when(store.trace(any())).thenReturn(spans);
        var result=queries().trace(window());
        assertThat(result.nodes()).hasSize(1000);
        assertThat(result.nodes().getLast().depth()).isEqualTo(999);
        assertThat(result.truncated()).isTrue();
        assertThat(result.completeness()).isEqualTo("INCOMPLETE");
    }
    @Test void samplingBoundaryIsSerializedForEmptyAndNonemptyEvidence() {
        when(store.trace(any())).thenReturn(List.of()); when(store.search(any())).thenReturn(List.of());
        var empty=queries().trace(window());
        var search=queries().search(new TraceSearch("orders",null,START,START.plusSeconds(60),null,10));
        var topology=new ServiceTopology(queries(),store).query("orders",null,START,START.plusSeconds(60));
        when(store.trace(any())).thenReturn(List.of(span(1,null,0,100,SpanStatus.OK)));
        var json=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        for (var result:List.of(empty,search,topology,queries().trace(window()))) {
            var coverage=json.valueToTree(result).path("traceCoverage");
            assertThat(coverage.path("samplingPossible").asBoolean()).isTrue();
            assertThat(coverage.path("populationCoverage").asText()).isEqualTo("UNKNOWN");
            assertThat(coverage.path("historicalPolicy").asText()).isEqualTo("UNKNOWN");
            assertThat(coverage.path("requestTotalsAvailable").asBoolean(true)).isFalse();
            assertThat(coverage.path("notice").asText()).contains("采样");
        }
    }
    private TraceQueries queries() { return new TraceQueries(store,validators.getValidator()); }
    private TraceWindow window() { return new TraceWindow(TRACE,START,START.plusSeconds(60)); }
    private static String id(int value) { return String.format("%016x",value); }
    private TraceSpan span(int id,String parent,long start,long end,SpanStatus status) {
        return new TraceSpan(TRACE,id(id),parent,"orders","one","checkout",SpanKind.SERVER,START.plusMillis(start),START.plusMillis(end),status,"",Map.of());
    }
}
