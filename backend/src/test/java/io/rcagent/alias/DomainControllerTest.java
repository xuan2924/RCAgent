package io.rcagent.alias;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.ApiErrors;
import io.rcagent.common.BusinessException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = DomainController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class})
class DomainControllerTest {
    private static final String BODY = "{\"id\":\"shop\",\"name\":\"Shop\"}";

    @Autowired MockMvc mvc;
    @MockitoBean DomainService domains;

    @Test void administratorCreatesAndListsDomains() throws Exception {
        mvc.perform(post("/api/domains").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated());
        verify(domains).create(new Domain("shop", "Shop"));

        when(domains.list()).thenReturn(List.of(new Domain("shop", "Shop")));
        mvc.perform(get("/api/domains").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("shop"))
                .andExpect(jsonPath("$[0].name").value("Shop"));
    }

    @Test void duplicateIsReportedAs409WithAStableErrorCode() throws Exception {
        doThrow(new BusinessException("DOMAIN_CONFLICT", "业务域标识已存在", HttpStatus.CONFLICT))
                .when(domains).create(any());

        mvc.perform(post("/api/domains").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOMAIN_CONFLICT"));
    }

    @Test void updateAndDeleteUseTheDomainIdInThePath() throws Exception {
        mvc.perform(put("/api/domains/shop").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Online Shop\"}"))
                .andExpect(status().isNoContent());
        verify(domains).update(new Domain("shop", "Online Shop"));

        doThrow(new BusinessException("DOMAIN_IN_USE", "业务域仍被服务别名引用，无法删除", HttpStatus.CONFLICT))
                .when(domains).delete("shop");
        mvc.perform(delete("/api/domains/shop").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOMAIN_IN_USE"));
    }

    @Test void anonymousIs401AndNonAdministratorIs403() throws Exception {
        mvc.perform(get("/api/domains")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/domains").with(user("reader").roles("USER"))).andExpect(status().isForbidden());
    }

    @Test void invalidDomainIdIsRejectedBeforeReachingTheService() throws Exception {
        mvc.perform(post("/api/domains").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"Bad Id\",\"name\":\"X\"}"))
                .andExpect(status().isBadRequest());
    }
}
