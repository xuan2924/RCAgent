package io.rcagent.alias;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.ApiErrors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Role matrix for alias and domain maintenance: reads follow the default GET rule (VIEWER), writes need ADMIN plus CSRF. */
@WebMvcTest(controllers = {ServiceAliasController.class, DomainController.class}, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class})
class AliasDomainRoleAccessTest {
    private static final String ALIAS = "{\"alias\":\"a1\",\"sourceSystem\":\"zabbix\",\"canonicalService\":\"orders\",\"domainId\":\"shop\"}";
    private static final String DOMAIN = "{\"id\":\"shop\",\"name\":\"Shop\"}";
    private static final String RENAME = "{\"name\":\"Shop 2\"}";

    @Autowired MockMvc mvc;
    @MockitoBean ServiceAliasService aliases;
    @MockitoBean DomainService domains;

    @Test void everyRoleCanReadAliasesAndDomains() throws Exception {
        for (String role : new String[] {"VIEWER", "OPERATOR", "APPROVER", "ADMIN"}) {
            mvc.perform(get("/api/service-aliases").with(user("u").roles(role))).andExpect(status().isOk());
            mvc.perform(get("/api/domains").with(user("u").roles(role))).andExpect(status().isOk());
        }
    }

    @Test void writesBelowAdminAreForbiddenOnEveryVerb() throws Exception {
        for (String role : new String[] {"VIEWER", "OPERATOR", "APPROVER"}) {
            mvc.perform(post("/api/service-aliases").with(user("u").roles(role)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(ALIAS)).andExpect(status().isForbidden());
            mvc.perform(put("/api/service-aliases").with(user("u").roles(role)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(ALIAS)).andExpect(status().isForbidden());
            mvc.perform(delete("/api/service-aliases").param("alias", "a1").with(user("u").roles(role)).with(csrf())).andExpect(status().isForbidden());
            mvc.perform(post("/api/domains").with(user("u").roles(role)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(DOMAIN)).andExpect(status().isForbidden());
            mvc.perform(put("/api/domains/shop").with(user("u").roles(role)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(RENAME)).andExpect(status().isForbidden());
            mvc.perform(delete("/api/domains/shop").with(user("u").roles(role)).with(csrf())).andExpect(status().isForbidden());
        }
    }

    @Test void adminWritesRequireCsrf() throws Exception {
        mvc.perform(post("/api/service-aliases").with(user("admin").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON).content(ALIAS)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/domains/shop").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/service-aliases").with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(ALIAS)).andExpect(status().isCreated());
    }
}
