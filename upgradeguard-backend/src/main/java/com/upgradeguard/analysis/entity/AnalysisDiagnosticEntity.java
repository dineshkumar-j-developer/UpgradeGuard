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
@Table(name = "analysis_diagnostics")
public class AnalysisDiagnosticEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_run_id", nullable = false)
    private AnalysisRunEntity analysisRun;

    @Column(name = "source_file", length = 512)
    private String sourceFile;

    @Column(name = "severity", nullable = false, length = 32)
    private String severity;

    @Column(name = "message", nullable = false, columnDefinition = "TEXT")
    private String message;

    protected AnalysisDiagnosticEntity() {
    }

    public AnalysisDiagnosticEntity(String sourceFile, String severity, String message) {
        this.sourceFile = sourceFile;
        this.severity = severity;
        this.message = message;
    }

    void setAnalysisRun(AnalysisRunEntity analysisRun) {
        this.analysisRun = analysisRun;
    }

    public UUID getId() { return id; }
    public String getSourceFile() { return sourceFile; }
    public String getSeverity() { return severity; }
    public String getMessage() { return message; }
}
