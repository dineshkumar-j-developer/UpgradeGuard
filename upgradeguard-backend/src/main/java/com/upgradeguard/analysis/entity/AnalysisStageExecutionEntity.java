package com.upgradeguard.analysis.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "analysis_stage_executions")
public class AnalysisStageExecutionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_run_id", nullable = false)
    private AnalysisRunEntity analysisRun;

    @Column(name = "stage_name", nullable = false, length = 64)
    private String stageName;

    @Column(name = "stage_status", nullable = false, length = 40)
    private String stageStatus;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "detail", columnDefinition = "TEXT")
    private String detail;

    protected AnalysisStageExecutionEntity() {
    }

    public AnalysisStageExecutionEntity(
            String stageName,
            String stageStatus,
            long durationMs,
            String detail
    ) {
        this.stageName = stageName;
        this.stageStatus = stageStatus;
        this.durationMs = durationMs;
        this.detail = detail;
    }

    void setAnalysisRun(AnalysisRunEntity analysisRun) {
        this.analysisRun = analysisRun;
    }

    public UUID getId() { return id; }
    public String getStageName() { return stageName; }
    public String getStageStatus() { return stageStatus; }
    public long getDurationMs() { return durationMs; }
    public String getDetail() { return detail; }
}
