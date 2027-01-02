package com.upgradeguard.security;

import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.BuildContextSummaryResponse;
import com.upgradeguard.analysis.job.AnalysisJobRepository;
import com.upgradeguard.analysis.job.AnalysisJobService;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.common.exception.RateLimitExceededException;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.identity.dto.AuthDtos.IssuedSession;
import com.upgradeguard.identity.dto.AuthDtos.RegisterRequest;
import com.upgradeguard.identity.service.AuthService;
import com.upgradeguard.project.service.ProjectService;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.validation.dto.ValidationRequest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real PostgreSQL + real HTTP security filter-chain verification pass for
 * UG-SEC-001 (cross-user IDOR across all user-owned surfaces) and
 * UG-SEC-004 (concurrent active-job quota enforcement & release).
 */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityVerificationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private ProjectService projectService;

    @Autowired
    private AnalysisPersistenceService analysisPersistenceService;

    @Autowired
    private AnalysisJobService jobService;

    @Autowired
    private AnalysisJobRepository jobRepository;

    @Test
    void twoUserHttpIsolationAcrossProjectsRepositoriesAnalysesFindingsPdfAndJobs() throws Exception {
        IssuedSession sessionA = register("sec-a-" + UUID.randomUUID() + "@upgradeguard.dev");
        IssuedSession sessionB = register("sec-b-" + UUID.randomUUID() + "@upgradeguard.dev");
        UUID userAId = sessionA.response().user().id();
        String tokenA = "Bearer " + sessionA.response().accessToken();
        String tokenB = "Bearer " + sessionB.response().accessToken();

        // User A owns a project, an analysis run, and a job
        var projectA = projectService.createProject(userAId, "A-Private", "desc", "https://github.com/org/a");
        String analysisId = "an-sec-" + UUID.randomUUID().toString().substring(0, 8);
        analysisPersistenceService.save(new AnalysisResponse(
                analysisId,
                AnalysisOverallStatus.COMPLETED,
                new ProjectInfoResponse("https://github.com/org/a", "sha-a"),
                List.of(),
                new BuildContextSummaryResponse(1, 32, false, List.of("ctx-1")),
                null, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of(), null
        ), userAId, null, null);
        var jobA = jobService.submitJob(userAId, minimalValidationRequest());

        // Unauthenticated requests -> 401 across endpoints
        mockMvc.perform(get("/api/projects/" + projectA.id())).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/projects/" + projectA.id())).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/analysis/" + analysisId)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/analyses/" + analysisId + "/findings")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/analysis/" + analysisId + "/report/pdf")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/analyses/" + analysisId + "/report/pdf")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/analysis/jobs/" + jobA.jobId())).andExpect(status().isUnauthorized());

        // User B cross-user reads/mutations/deletes -> 404 (no existence leak)
        mockMvc.perform(get("/api/projects/" + projectA.id()).header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/projects/" + projectA.id()).header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/projects/" + projectA.id() + "/repositories").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/projects/" + projectA.id() + "/repositories")
                        .header(HttpHeaders.AUTHORIZATION, tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repositoryUrl\":\"https://github.com/org/evil\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/projects/" + projectA.id()).header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/analysis/" + analysisId).header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/analysis/" + analysisId + "/findings").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/analyses/" + analysisId + "/findings").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/analysis/" + analysisId + "/report/pdf").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/analyses/" + analysisId + "/report/pdf").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/analysis/" + analysisId).header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/analysis/jobs/" + jobA.jobId()).header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/analysis/jobs/" + jobA.jobId() + "/cancel").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/analysis/jobs/" + jobA.jobId() + "/retry").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isNotFound());

        // User B history & jobs listings must not contain User A's records
        mockMvc.perform(get("/api/analysis").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/v1/analysis/jobs").header(HttpHeaders.AUTHORIZATION, tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));

        // User A can still access own resources (and PDF report returns 200 application/pdf)
        mockMvc.perform(get("/api/analysis/" + analysisId).header(HttpHeaders.AUTHORIZATION, tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisId").value(analysisId));
        mockMvc.perform(get("/api/v1/analyses/" + analysisId + "/report/pdf").header(HttpHeaders.AUTHORIZATION, tokenA))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE));
        mockMvc.perform(get("/api/v1/analysis/jobs/" + jobA.jobId()).header(HttpHeaders.AUTHORIZATION, tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value(jobA.jobId()));
    }

    @Test
    void concurrentSubmissionsCannotBypassPerUserActiveJobQuotaAndCancelReleasesSlot() throws Exception {
        IssuedSession session = register("quota-" + UUID.randomUUID() + "@upgradeguard.dev");
        UUID userId = session.response().user().id();

        int threads = 10;
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger(0);
        AtomicInteger rejected = new AtomicInteger(0);
        List<String> createdIds = java.util.Collections.synchronizedList(new ArrayList<>());

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    gate.await();
                    try {
                        var created = jobService.submitJob(userId, minimalValidationRequest());
                        createdIds.add(created.jobId());
                        succeeded.incrementAndGet();
                    } catch (RateLimitExceededException ex) {
                        rejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            gate.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        // Default per-user active quota is 5
        assertEquals(5, succeeded.get(), "Exactly 5 concurrent submissions may pass per-user quota");
        assertEquals(5, rejected.get(), "Remaining 5 concurrent submissions must be rejected");

        // Cancelling one QUEUED job transitions it to CANCELLED and immediately frees a quota slot
        jobService.requestCancellation(userId, createdIds.get(0));
        var replacement = jobService.submitJob(userId, minimalValidationRequest());
        assertEquals("QUEUED", replacement.status().name());
    }

    private IssuedSession register(String email) {
        return authService.register(new RegisterRequest(email, "VeryStrongPassword!2026", "Sec User"), "127.0.0.1");
    }

    private ValidationRequest minimalValidationRequest() {
        return new ValidationRequest(
                "https://github.com/org/repo",
                null,
                List.of(new UpgradeProposalInput("com.test", "lib", "2.0.0", null, null, null, null)),
                null, null, null, null, null, null,
                true, null, 1, null, null
        );
    }
}
