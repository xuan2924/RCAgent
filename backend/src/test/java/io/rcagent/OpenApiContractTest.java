package io.rcagent;

import io.rcagent.telemetry.ingest.KafkaTelemetryHealth;
import io.rcagent.telemetry.ingest.KafkaTelemetryHealthController;
import io.rcagent.telemetry.logs.LogQueries;
import io.rcagent.telemetry.logs.LogQueryController;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQueryController;
import io.rcagent.telemetry.read.ReadBulkheads;
import io.rcagent.telemetry.signals.CorrelationController;
import io.rcagent.telemetry.signals.ObservationDiscovery;
import io.rcagent.telemetry.signals.ObservationDiscoveryController;
import io.rcagent.telemetry.signals.ServiceTopology;
import io.rcagent.telemetry.signals.SignalCorrelation;
import io.rcagent.telemetry.signals.TopologyController;
import io.rcagent.telemetry.traces.TraceQueries;
import io.rcagent.telemetry.traces.TraceQueryController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.auth.SecurityConfig;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ObservationDiscoveryController.class, io.rcagent.attachment.AttachmentController.class,
        io.rcagent.agent.AgentController.class, io.rcagent.agent.ReportFeedbackController.class,
        io.rcagent.agent.ReportFeedbackSummaryController.class,
        io.rcagent.alias.ServiceAliasController.class, io.rcagent.alias.DomainController.class,
        io.rcagent.task.TaskController.class, io.rcagent.knowledge.EmbeddingController.class,
        LogQueryController.class, MetricQueryController.class, TraceQueryController.class,
        CorrelationController.class, TopologyController.class,
        io.rcagent.remediation.RemediationApprovalController.class,
        io.rcagent.outbox.OutboundEventController.class,
        io.rcagent.alert.AlertQueryController.class, io.rcagent.knowledge.KnowledgeController.class,
        io.rcagent.agent.ToolPolicyController.class, io.rcagent.agent.TaskAttemptsController.class,
        io.rcagent.agent.ReportKnowledgeController.class,
        io.rcagent.task.RuntimeConfigController.class,
        io.rcagent.auth.SessionController.class, io.rcagent.telemetry.ingest.KafkaTelemetryHealthController.class,
        io.rcagent.telemetry.changes.ChangeEventWebhookController.class,
        io.rcagent.telemetry.changes.ChangeEventQueryController.class}, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ReadBulkheads.class})
@ImportAutoConfiguration({SpringDocConfiguration.class, SpringDocConfigProperties.class, SpringDocWebMvcConfiguration.class})
class OpenApiContractTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean ObservationDiscovery discovery;
    @MockitoBean io.rcagent.alias.ServiceAliasService aliases;
    @MockitoBean io.rcagent.attachment.AttachmentService attachmentService;
    @MockitoBean io.rcagent.task.TaskService taskService;
    @MockitoBean io.rcagent.task.RuntimeConfigStore runtimeConfigStore;
    @MockitoBean io.rcagent.agent.AgentSettingsService agentSettings;
    @MockitoBean io.rcagent.agent.AgentWorkspaceQueries agentQueries;
    @MockitoBean io.rcagent.agent.AgentEventStreams agentStreams;
    @MockitoBean io.rcagent.agent.ReportFeedbackService reportFeedback;
    @MockitoBean io.rcagent.agent.ReportKnowledgeService reportKnowledgeService;
    @MockitoBean io.rcagent.knowledge.EmbeddingConfigurationService embeddingConfiguration;
    @MockitoBean io.rcagent.alias.DomainService domainService;
    @MockitoBean LogQueries logQueries;
    @MockitoBean MetricQueries metricQueries;
    @MockitoBean TraceQueries traceQueries;
    @MockitoBean SignalCorrelation signalCorrelation;
    @MockitoBean ServiceTopology serviceTopology;
    @MockitoBean io.rcagent.remediation.RemediationApprovalService remediationApprovalService;
    @MockitoBean io.rcagent.remediation.RecoveryVerificationService recoveryVerificationService;
    @MockitoBean io.rcagent.outbox.OutboundEventService outboundEventService;
    @MockitoBean io.rcagent.alert.AlertQueries alertQueries;
    @MockitoBean io.rcagent.knowledge.KnowledgeService knowledgeService;
    @MockitoBean io.rcagent.agent.ToolPolicyService toolPolicyService;
    @MockitoBean io.rcagent.agent.TaskAttemptsService taskAttemptsService;
    @MockitoBean KafkaTelemetryHealth kafkaTelemetryHealth;
    @MockitoBean io.rcagent.telemetry.changes.ChangeEventService changeEventService;

    @Test void apiDocsRequireAdministrator() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v3/api-docs").with(user("reader").roles("USER"))).andExpect(status().isForbidden());
    }

    @Test void apiDocsDescribeServiceCatalogWithStrongTypes() throws Exception {
        String body = mvc.perform(get("/v3/api-docs").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode doc = json.readTree(body);

        JsonNode content = doc.at("/paths/~1api~1telemetry~1services/get/responses/200/content");
        assertThat(content.isObject()).as("services operation documents a 200 response body").isTrue();
        String ref = content.elements().next().at("/schema/$ref").asText();
        assertThat(ref).isEqualTo("#/components/schemas/ServicesResult");

        JsonNode schema = doc.at("/components/schemas/ServicesResult");
        assertThat(schema.at("/properties/services/type").asText()).isEqualTo("array");
        assertThat(schema.at("/properties/services/items/type").asText()).isEqualTo("string");
        assertThat(schema.at("/properties/truncated/type").asText()).isEqualTo("boolean");
        assertThat(schema.at("/properties/start/type").asText()).isEqualTo("string");
        assertThat(schema.at("/properties/start/format").asText()).isEqualTo("date-time");
        assertThat(schema.at("/properties/end/format").asText()).isEqualTo("date-time");
        List<String> required = new ArrayList<>();
        schema.path("required").forEach(n -> required.add(n.asText()));
        assertThat(required).containsExactlyInAnyOrder("services", "truncated", "start", "end", "nextCursor");
    }

    @Test void apiDocsCoverSessionAndKafkaHealthEndpoints() throws Exception {
        String body = mvc.perform(get("/v3/api-docs").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode doc = json.readTree(body);

        assertThat(doc.at("/paths/~1api~1session~1csrf/get").isObject()).as("CSRF bootstrap endpoint is documented").isTrue();
        assertThat(doc.at("/paths/~1api~1telemetry~1kafka-health/get").isObject()).as("Kafka health endpoint is documented").isTrue();
        assertThat(doc.at("/paths/~1api~1telemetry~1changes/get").isObject()).as("change timeline is documented").isTrue();
        assertThat(doc.at("/paths/~1api~1changes~1webhook/post").isObject()).as("change webhook is documented").isTrue();
    }

    /** 前端类型生成的唯一输入；契约变更后用 -Dopenapi.update=true 重新生成并提交。 */
    static final java.nio.file.Path COMMITTED_SPEC = java.nio.file.Path.of("..", "frontend", "openapi", "rcagent-api.json");

    @Test void committedSpecMatchesLiveContract() throws Exception {
        String body = mvc.perform(get("/v3/api-docs").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        ObjectMapper canonical = new ObjectMapper()
                .configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        Object tree = canonical.readValue(body, Object.class);
        String live = canonical.writerWithDefaultPrettyPrinter().writeValueAsString(tree).replace("\r\n", "\n") + "\n";
        if (Boolean.getBoolean("openapi.update")) {
            java.nio.file.Files.createDirectories(COMMITTED_SPEC.getParent());
            java.nio.file.Files.writeString(COMMITTED_SPEC, live);
        }
        assertThat(COMMITTED_SPEC).as("committed OpenAPI spec exists; regenerate with -Dopenapi.update=true").exists();
        String committed = java.nio.file.Files.readString(COMMITTED_SPEC).replace("\r\n", "\n");
        assertThat(committed).as("backend contract changed: run mvn test -Dtest=OpenApiContractTest -Dopenapi.update=true, then npm run generate:api-types")
                .isEqualTo(live);
    }
}
