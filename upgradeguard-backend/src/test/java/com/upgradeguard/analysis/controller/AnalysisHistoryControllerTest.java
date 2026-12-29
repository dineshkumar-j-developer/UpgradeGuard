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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnalysisHistoryControllerTest {

    private AnalysisPersistenceService persistenceService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        persistenceService = mock(AnalysisPersistenceService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AnalysisController(null, persistenceService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldListRetrieveAndDeletePersistedAnalyses() throws Exception {
        AnalysisSummaryItemResponse item = new AnalysisSummaryItemResponse(
                "an-1", "https://github.com/org/repo", "sha1", "COMPLETED",
                "LOW", 5, "HIGH", 1, 1, 0, 0, 1, 0, "COMPLETED", Instant.parse("2026-12-28T10:00:00Z")
        );
        when(persistenceService.findHistory(any(), any(), any(), any(), anyInt(), anyInt(), anyString(), anyString()))
                .thenReturn(new AnalysisHistoryPageResponse(List.of(item), 0, 20, 1, 1));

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
        when(persistenceService.getByAnalysisId("an-1")).thenReturn(full);

        mockMvc.perform(get("/api/analysis/an-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisId").value("an-1"))
                .andExpect(jsonPath("$.overallStatus").value("COMPLETED"));

        doNothing().when(persistenceService).deleteByAnalysisId("an-1");
        mockMvc.perform(delete("/api/analysis/an-1"))
                .andExpect(status().isNoContent());
    }

    @Test
    void shouldReturnNotFoundAndInternalServerErrorAppropriately() throws Exception {
        when(persistenceService.getByAnalysisId("missing")).thenThrow(new AnalysisNotFoundException("missing"));
        mockMvc.perform(get("/api/analysis/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Analysis Not Found"));

        when(persistenceService.getByAnalysisId("broken"))
                .thenThrow(new AnalysisPersistenceException("DB unavailable", new RuntimeException("boom")));
        mockMvc.perform(get("/api/analysis/broken"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.title").value("Analysis Persistence Failed"));
    }
}
