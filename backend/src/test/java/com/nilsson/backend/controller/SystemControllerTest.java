package com.nilsson.backend.controller;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.ArgumentMatchers.any;
import com.nilsson.backend.model.ImageSort;
import com.nilsson.backend.model.AppSettings;
import com.nilsson.backend.config.AppConfig.AppInfo;
import com.nilsson.backend.service.FtsService;
import com.nilsson.backend.service.PathService;
import com.nilsson.backend.service.UserDataManager;
import com.nilsson.backend.service.IndexingService;
import com.nilsson.backend.service.DatabaseService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration test suite for the {@link SystemController}, validating the REST API endpoints
 * for system maintenance, configuration, and diagnostics.
 * <p>
 * This class ensures that administrative and maintenance operations are correctly
 * exposed and delegated by verifying:
 * <ul>
 *   <li><b>Database Maintenance:</b> Confirms that requests to clear application data
 *   are correctly routed to the data manager.</li>
 *   <li><b>Configuration Access:</b> Validates the retrieval of system settings such
 *   as excluded paths and application version information.</li>
 *   <li><b>Index Management:</b> Ensures that background tasks like FTS index rebuilding
 *   are triggered with the appropriate HTTP status codes (e.g., 202 Accepted).</li>
 * </ul>
 */
@WebMvcTest(SystemController.class)
@ActiveProfiles("test")
class SystemControllerTest {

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

    @Test
    @DisplayName("POST /api/system/clear-database should invoke data manager")
    void clearDatabase_ShouldInvokeService() throws Exception {
        mockMvc.perform(post("/api/system/clear-database"))
                .andExpect(status().isOk());

        verify(userDataManager).clearDatabase();
    }

    @Test
    @DisplayName("POST /api/system/re-index-all should re-read the files without clearing anything")
    void reIndexAll_ShouldKeepUserData() throws Exception {
        mockMvc.perform(post("/api/system/re-index-all"))
                .andExpect(status().isAccepted());

        verify(indexingService, timeout(5000)).reindexLibrary();
        verify(userDataManager, never()).clearDatabase();
    }

    @Test
    @DisplayName("GET /api/system/excluded-paths should return list of paths")
    void getExcludedPaths_ShouldReturnList() throws Exception {
        when(userDataManager.getExcludedPaths()).thenReturn(List.of("/path1", "/path2"));

        mockMvc.perform(get("/api/system/excluded-paths"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("POST /api/system/rebuild-fts-index should return 202 Accepted")
    void rebuildFtsIndex_ShouldReturnAccepted() throws Exception {
        mockMvc.perform(post("/api/system/rebuild-fts-index"))
                .andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("GET /api/system/sort should return the saved sort")
    void getSort_ShouldReturnSavedSort() throws Exception {
        AppSettings settings = new AppSettings();
        settings.setSort(ImageSort.NAME_ASC);
        when(userDataManager.getSettings()).thenReturn(settings);

        mockMvc.perform(get("/api/system/sort"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"sort\":\"NAME_ASC\"}"));
    }

    @Test
    @DisplayName("POST /api/system/sort should reject an unknown sort without saving")
    void setSort_UnknownSort_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(post("/api/system/sort").param("sort", "RANDOM"))
                .andExpect(status().isBadRequest());

        verify(userDataManager, never()).updateSettings(any());
    }
}
