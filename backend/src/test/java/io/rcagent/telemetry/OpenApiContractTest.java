package io.rcagent.telemetry;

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

@WebMvcTest(controllers = ObservationDiscoveryController.class, properties = {
        "rcagent.auth.username=admin",
        "rcagent.auth.password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
@ImportAutoConfiguration({SpringDocConfiguration.class, SpringDocConfigProperties.class, SpringDocWebMvcConfiguration.class})
class OpenApiContractTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean ObservationDiscovery discovery;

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
        assertThat(required).containsExactlyInAnyOrder("services", "truncated", "start", "end");
    }
}
