package io.rcagent.alias;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.ApiErrors;
import io.rcagent.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = ServiceAliasController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class})
class ServiceAliasControllerTest {
    private static final String BODY =
            "{\"alias\":\"order-svc-prom\",\"sourceSystem\":\"prometheus\",\"canonicalService\":\"orders\",\"domainId\":\"shop\"}";

    @Autowired MockMvc mvc;
    @MockitoBean ServiceAliasService aliases;

    @Test void administratorRegistersAnAliasAndTheActorIsRecorded() throws Exception {
        mvc.perform(post("/api/service-aliases").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated());

        verify(aliases).create(eq(new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop")), eq("admin"));
    }

    @Test void conflictingMappingIsReportedAs409WithAStableErrorCode() throws Exception {
        doThrow(new BusinessException("ALIAS_CONFLICT", "别名已映射到其他规范服务或业务域", HttpStatus.CONFLICT))
                .when(aliases).create(any(), any());

        mvc.perform(post("/api/service-aliases").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALIAS_CONFLICT"));
    }

    @Test void anonymousIs401AndNonAdministratorIs403() throws Exception {
        mvc.perform(post("/api/service-aliases").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/service-aliases").with(user("reader").roles("USER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
    }

    @Test void administratorListsAliasesFilteredByDomain() throws Exception {
        org.mockito.Mockito.when(aliases.list("shop", null)).thenReturn(java.util.List.of(
                new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop")));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/service-aliases")
                        .param("domainId", "shop").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].alias").value("order-svc-prom"))
                .andExpect(jsonPath("$[0].canonicalService").value("orders"));
    }

    @Test void updateUsesPutAndRecordsTheActor() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/service-aliases")
                        .with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isNoContent());

        verify(aliases).update(eq(new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop")), eq("admin"));
    }

    @Test void deleteTakesTheAliasAsQueryParameterAndUnknownAliasIs404() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/service-aliases")
                        .param("alias", "a/b").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isNoContent());
        verify(aliases).delete("a/b", null, null);

        doThrow(new BusinessException("ALIAS_NOT_FOUND", "别名不存在", HttpStatus.NOT_FOUND))
                .when(aliases).delete("gone", null, null);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/service-aliases")
                        .param("alias", "gone").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ALIAS_NOT_FOUND"));
    }

    @Test void blankCanonicalServiceIsRejectedBeforeReachingTheService() throws Exception {
        mvc.perform(post("/api/service-aliases").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("\"orders\"", "\"\"")))
                .andExpect(status().isBadRequest());
    }
}
