package com.upgradeguard.impact.persistence;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "impact_findings",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_impact_finding",
                columnNames = {
                        "snapshot_id",
                        "module_source_file",
                        "context_key",
                        "dimension",
                        "finding_code",
                        "signature_hash"
                }
        )
)
public class ImpactFindingEntity {

    @Id
    private UUID id;

    @Column(name = "snapshot_id", nullable = false)
    private UUID snapshotId;

    @Column(name = "repository_id", nullable = false)
    private UUID repositoryId;

    @Column(name = "owner_user_id", nullable = false)
    private UUID ownerUserId;

    @Column(name = "module_source_file", nullable = false, length = 512)
    private String moduleSourceFile;

    @Column(name = "context_key", nullable = false, length = 120)
    private String contextKey;

    @Column(name = "dimension", nullable = false, length = 40)
    private String dimension;

    @Column(name = "finding_code", nullable = false, length = 80)
    private String findingCode;

    @Column(name = "risk_category", nullable = false, length = 30)
    private String riskCategory;

    @Column(name = "confidence_level", nullable = false, length = 20)
    private String confidenceLevel;

    @Column(name = "graph_completeness", nullable = false, length = 20)
    private String graphCompleteness;

    @Column(name = "signature_algorithm", nullable = false, length = 20)
    private String signatureAlgorithm = "SHA-256";

    @Column(name = "signature_hash", nullable = false, length = 64)
    private String signatureHash = "";

    @Column(name = "summary", nullable = false, columnDefinition = "text")
    private String summary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "diagnostics_json", nullable = false, columnDefinition = "jsonb")
    private String diagnosticsJson = "[]";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ImpactFindingEntity() {
    }

    public ImpactFindingEntity(
            UUID snapshotId,
            UUID repositoryId,
            UUID ownerUserId,
            String moduleSourceFile,
            String contextKey,
            String dimension,
            String findingCode,
            String riskCategory,
            String confidenceLevel,
            String graphCompleteness,
            String signatureAlgorithm,
            String signatureHash,
            String summary,
            String diagnosticsJson
    ) {
        if ("UNKNOWN".equals(confidenceLevel) && "LOW".equals(riskCategory)) {
            throw new IllegalArgumentException("UNKNOWN confidence must never be persisted as LOW risk.");
        }
        this.id = UUID.randomUUID();
        this.snapshotId = snapshotId;
        this.repositoryId = repositoryId;
        this.ownerUserId = ownerUserId;
        this.moduleSourceFile = moduleSourceFile;
        this.contextKey = contextKey;
        this.dimension = dimension;
        this.findingCode = findingCode;
        this.riskCategory = riskCategory;
        this.confidenceLevel = confidenceLevel;
        this.graphCompleteness = graphCompleteness;
        this.signatureAlgorithm = signatureAlgorithm == null || signatureAlgorithm.isBlank()
                ? "SHA-256"
                : signatureAlgorithm;
        this.signatureHash = signatureHash == null ? "" : signatureHash;
        this.summary = summary;
        this.diagnosticsJson = diagnosticsJson == null || diagnosticsJson.isBlank() ? "[]" : diagnosticsJson;
    }

    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public void updateDetails(
            String riskCategory,
            String confidenceLevel,
            String graphCompleteness,
            String signatureAlgorithm,
            String summary,
            String diagnosticsJson
    ) {
        if ("UNKNOWN".equals(confidenceLevel) && "LOW".equals(riskCategory)) {
            throw new IllegalArgumentException("UNKNOWN confidence must never be persisted as LOW risk.");
        }
        this.riskCategory = riskCategory;
        this.confidenceLevel = confidenceLevel;
        this.graphCompleteness = graphCompleteness;
        this.signatureAlgorithm = signatureAlgorithm == null || signatureAlgorithm.isBlank()
                ? "SHA-256"
                : signatureAlgorithm;
        this.summary = summary;
        this.diagnosticsJson = diagnosticsJson == null || diagnosticsJson.isBlank() ? "[]" : diagnosticsJson;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSnapshotId() {
        return snapshotId;
    }

    public UUID getRepositoryId() {
        return repositoryId;
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public String getModuleSourceFile() {
        return moduleSourceFile;
    }

    public String getContextKey() {
        return contextKey;
    }

    public String getDimension() {
        return dimension;
    }

    public String getFindingCode() {
        return findingCode;
    }

    public String getRiskCategory() {
        return riskCategory;
    }

    public String getConfidenceLevel() {
        return confidenceLevel;
    }

    public String getGraphCompleteness() {
        return graphCompleteness;
    }

    public String getSignatureAlgorithm() {
        return signatureAlgorithm;
    }

    public String getSignatureHash() {
        return signatureHash;
    }

    public String getSummary() {
        return summary;
    }

    public String getDiagnosticsJson() {
        return diagnosticsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
