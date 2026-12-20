package com.nilsson.backend.config;

import com.nilsson.backend.config.AppConfig.AppInfo;
import com.nilsson.backend.controller.SystemController;
import com.nilsson.backend.service.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The handshake token guards the whole API. Other controller tests run with the "test"
 * profile, which switches it off, so this one deliberately does not.
 */
@WebMvcTest(SystemController.class)
class HandshakeSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserDataManager userDataManager;
    @MockitoBean
    private FtsService ftsService;
    @MockitoBean
    private PathService pathService;
    @MockitoBean
    private IndexingService indexingService;
    @MockitoBean
    private DatabaseService databaseService;
    @MockitoBean
    private DataSource dataSource;
    @MockitoBean
    private AppInfo appInfo;

    private static final String CLEAR = "/api/system/clear-database";

    @Test
    @DisplayName("a request without the token, or with a wrong one, is refused before the handler")
    void refusesWithoutValidToken() throws Exception {
        mockMvc.perform(post(CLEAR)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(CLEAR).header(HttpHeaders.AUTHORIZATION, "Bearer wrong"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(CLEAR).param("token", "wrong")).andExpect(status().isUnauthorized());

        verify(userDataManager, never()).clearDatabase();
    }

    @Test
    @DisplayName("the token is accepted as a bearer header or a query parameter")
    void acceptsToken() throws Exception {
        String token = SecurityConfig.getHandshakeToken();

        mockMvc.perform(post(CLEAR).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(post(CLEAR).param("token", token)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("CORS preflight passes without a token")
    void allowsPreflight() throws Exception {
        mockMvc.perform(options(CLEAR)).andExpect(status().isOk());
        verify(userDataManager, never()).clearDatabase();
    }
}
