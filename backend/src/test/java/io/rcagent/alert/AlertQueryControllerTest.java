package io.rcagent.alert;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.ApiErrors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

@WebMvcTest(
        controllers = AlertQueryController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import({SecurityConfig.class, ApiErrors.class})
class AlertQueryControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean AlertQueries queries;
    @MockitoBean ServiceAliasService aliases;

    @Test
    void aliasAndDomainFilterTheCanonicalService() throws Exception {
        when(aliases.resolve("order-svc-prom", "shop"))
                .thenReturn(new ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));
        when(queries.list("orders", null, null, 20))
                .thenReturn(new AlertQueries.AlertPage<>(List.of(), false, null));

        mvc.perform(get("/api/alerts").param("service", "order-svc-prom").param("domain", "shop")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        verify(queries).list("orders", null, null, 20);
    }
}
