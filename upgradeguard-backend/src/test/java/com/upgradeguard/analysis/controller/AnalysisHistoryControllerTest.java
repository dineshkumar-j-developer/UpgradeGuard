package com.upgradeguard.analysis.controller;

import com.upgradeguard.analysis.dto.AnalysisHistoryPageResponse;
import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.AnalysisSummaryItemResponse;
import com.upgradeguard.analysis.dto.BuildContextSummaryResponse;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.exception.AnalysisPersistenceException;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.common.exception.GlobalExceptionHandler;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnalysisHistoryControllerTest {

    private static final UUID USER_A_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID USER_B_ID = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final AuthenticatedUser USER_A = new AuthenticatedUser(
            USER_A_ID, "a@example.com", "hash", "User A", "USER", true
    );
    private static final AuthenticatedUser USER_B = new AuthenticatedUser(
            USER_B_ID, "b@example.com", "hash", "User B", "USER", true
    );

    private AnalysisPersistenceService persistenceService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        persistenceService = mock(AnalysisPersistenceService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AnalysisController(null, persistenceService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldListRetrieveAndDeletePersistedAnalyses() throws Exception {
        authenticate(USER_A);
        AnalysisSummaryItemResponse item = new AnalysisSummaryItemResponse(
                "an-1", "https://github.com/org/repo", "sha1", "COMPLETED",
                "LOW", 5, "HIGH", 1, 1, 0, 0, 1, 0, "COMPLETED", Instant.parse("2026-12-28T10:00:00Z")
        );
        when(persistenceService.findHistoryForOwner(
                eq(USER_A_ID), any(), any(), any(), any(), anyInt(), anyInt(), anyString(), anyString()
        )).thenReturn(new AnalysisHistoryPageResponse(List.of(item), 0, 20, 1, 1));

        mockMvc.perform(get("/api/analysis")
                        .param("repositoryUrl", "https://github.com/org/repo")
                        .param("riskCategory", "LOW"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].analysisId").value("an-1"));

        AnalysisResponse full = new AnalysisResponse(
                "an-1", AnalysisOverallStatus.COMPLETED,
                new ProjectInfoResponse("https://github.com/org/repo", "sha1"),
                List.of(), new BuildContextSummaryResponse(1, 32, false, List.of("ctx-1")),
                null, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of(), null
        );
        when(persistenceService.getByAnalysisIdForOwner(USER_A_ID, "an-1")).thenReturn(full);

        mockMvc.perform(get("/api/analysis/an-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisId").value("an-1"))
                .andExpect(jsonPath("$.overallStatus").value("COMPLETED"));

        doNothing().when(persistenceService).deleteByAnalysisIdForOwner(USER_A_ID, "an-1");
        mockMvc.perform(delete("/api/analysis/an-1"))
                .andExpect(status().isNoContent());

        verify(persistenceService).findHistoryForOwner(eq(USER_A_ID), any(), any(), any(), any(), anyInt(), anyInt(), anyString(), anyString());
        verify(persistenceService).getByAnalysisIdForOwner(USER_A_ID, "an-1");
        verify(persistenceService).deleteByAnalysisIdForOwner(USER_A_ID, "an-1");
    }

    @Test
    void shouldReturnNotFoundAndInternalServerErrorAppropriately() throws Exception {
        authenticate(USER_A);
        when(persistenceService.getByAnalysisIdForOwner(USER_A_ID, "missing"))
                .thenThrow(new AnalysisNotFoundException("missing"));
        mockMvc.perform(get("/api/analysis/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Analysis Not Found"));

        when(persistenceService.getByAnalysisIdForOwner(USER_A_ID, "broken"))
                .thenThrow(new AnalysisPersistenceException("SELECT * FROM users failed", new RuntimeException("boom")));
        mockMvc.perform(get("/api/analysis/broken"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.title").value("Analysis Persistence Failed"))
                .andExpect(jsonPath("$.detail").value("Analysis persistence failed."));
    }

    @Test
    void shouldRejectUnauthenticatedRequestsToAllAnalysisEndpoints() throws Exception {
        mockMvc.perform(get("/api/analysis")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/analysis/an-1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/analysis/an-1/findings")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/analysis/an-1")).andExpect(status().isUnauthorized());
    }

    @Test
    void shouldReturnNotFoundForCrossUserRetrievalAndDeletion() throws Exception {
        authenticate(USER_B);
        when(persistenceService.getByAnalysisIdForOwner(USER_B_ID, "an-a"))
                .thenThrow(new AnalysisNotFoundException("Analysis not found: an-a"));
        doThrow(new AnalysisNotFoundException("Analysis not found: an-a"))
                .when(persistenceService).deleteByAnalysisIdForOwner(USER_B_ID, "an-a");

        mockMvc.perform(get("/api/analysis/an-a"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Analysis Not Found"));

        mockMvc.perform(delete("/api/analysis/an-a"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Analysis Not Found"));
    }

    private static void authenticate(AuthenticatedUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities())
        );
    }
}
