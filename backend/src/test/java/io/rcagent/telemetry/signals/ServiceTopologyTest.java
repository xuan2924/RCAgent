package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.traces.SpanKind;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.SpanStore;
import io.rcagent.telemetry.traces.TraceMatch;
import io.rcagent.telemetry.traces.TraceQueries;
import io.rcagent.telemetry.traces.TraceSpan;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ServiceTopologyTest {
    private static final Instant START=Instant.parse("2026-01-01T00:00:00Z");
    private static final String TRACE="00000000000000000000000000000001";
    @Test void aggregatesOnlyObservedCrossServiceParentRelations() {
        var queries=mock(TraceQueries.class); var store=mock(SpanStore.class);
        when(queries.search(any())).thenReturn(matches());
        when(store.select(any())).thenReturn(List.of(span(2,id(1),"orders",SpanStatus.ERROR),span(1,null,"gateway",SpanStatus.OK),span(3,id(2),"orders",SpanStatus.OK)));
        var result=new ServiceTopology(queries,store).query("gateway",null,START,START.plusSeconds(60));
        assertThat(result.edges()).hasSize(1);
        assertThat(result.edges().getFirst().source()).isEqualTo("gateway");
        assertThat(result.edges().getFirst().target()).isEqualTo("orders");
        assertThat(result.edges().getFirst().observedRelations()).isEqualTo(1);
        assertThat(result.edges().getFirst().errorRelations()).isEqualTo(1);
        assertThat(result.completeness()).isEqualTo("UNKNOWN");
    }
    @Test void missingParentsDoNotBecomeInventedServiceEdges() {
        var queries=mock(TraceQueries.class); var store=mock(SpanStore.class);
        when(queries.search(any())).thenReturn(matches());
        when(store.select(any())).thenReturn(List.of(span(2,id(1),"orders",SpanStatus.ERROR)));
        var result=new ServiceTopology(queries,store).query("orders",null,START,START.plusSeconds(60));
        assertThat(result.edges()).isEmpty();
        assertThat(result.issues().getFirst().missingParentIds()).containsExactly(id(1));
        assertThat(result.completeness()).isEqualTo("INCOMPLETE");
    }
    @Test void conflictsRetainAllObservedServicesButDoNotCreateEdges() {
        var queries=mock(TraceQueries.class); var store=mock(SpanStore.class);
        when(queries.search(any())).thenReturn(matches());
        when(store.select(any())).thenReturn(List.of(span(1,null,"gateway",SpanStatus.OK),span(1,null,"alternate",SpanStatus.ERROR),span(2,id(1),"orders",SpanStatus.OK)));
        var result=new ServiceTopology(queries,store).query("gateway",null,START,START.plusSeconds(60));
        assertThat(result.edges()).isEmpty();
        assertThat(result.nodes()).extracting(ServiceTopology.Node::service).containsExactly("alternate","gateway","orders");
        assertThat(result.nodes().getFirst().conflictingSpans()).isEqualTo(1);
        assertThat(result.nodes().getFirst().errorSpans()).isEqualTo(1);
    }
    @Test void noCandidatesAvoidsAnUnboundedSpanScan() {
        var queries=mock(TraceQueries.class); var store=mock(SpanStore.class);
        when(queries.search(any())).thenReturn(new TraceQueries.SearchResult(List.of(),false,"NO_DATA",START,START.plusSeconds(60),"CLICKHOUSE"));
        assertThat(new ServiceTopology(queries,store).query("orders",null,START,START.plusSeconds(60)).state()).isEqualTo("NO_DATA");
        verifyNoInteractions(store);
    }
    @Test void clientSpansExposeDatabaseAndMessagingDependenciesAsVirtualNodes() {
        var queries=mock(TraceQueries.class); var store=mock(SpanStore.class);
        when(queries.search(any())).thenReturn(matches());
        when(store.select(any())).thenReturn(List.of(
                span(1,null,"gateway",SpanStatus.OK,SpanKind.SERVER,Map.of()),
                span(2,id(1),"orders",SpanStatus.ERROR,SpanKind.CLIENT,Map.of("db.system","postgresql")),
                span(3,id(1),"orders",SpanStatus.OK,SpanKind.PRODUCER,Map.of("messaging.system","kafka"))));
        var result=new ServiceTopology(queries,store).query("gateway",null,START,START.plusSeconds(60));
        assertThat(result.nodes()).extracting(ServiceTopology.Node::service)
                .contains("db:postgresql","mq:kafka");
        assertThat(result.edges()).extracting(ServiceTopology.Edge::target)
                .contains("db:postgresql","mq:kafka");
        assertThat(result.nodes()).filteredOn(node -> node.service().equals("db:postgresql"))
                .singleElement().satisfies(node -> assertThat(node.errorSpans()).isEqualTo(1));
    }
    private TraceQueries.SearchResult matches() { return new TraceQueries.SearchResult(List.of(new TraceMatch(TRACE,START,START.plusSeconds(1),3,1)),false,"READY",START,START.plusSeconds(60),"CLICKHOUSE"); }
    private static String id(int id) { return String.format("%016x",id); }
    private TraceSpan span(int id,String parent,String service,SpanStatus status) {
        return span(id,parent,service,status,SpanKind.SERVER,Map.of());
    }
    private TraceSpan span(int id,String parent,String service,SpanStatus status,SpanKind kind,Map<String,String> attributes) {
        return new TraceSpan(TRACE,id(id),parent,service,"one","operation",kind,START,START.plusSeconds(1),status,"",attributes);
    }
}
