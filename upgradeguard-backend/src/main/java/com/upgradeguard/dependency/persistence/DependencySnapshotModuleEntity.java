package com.upgradeguard.dependency.persistence;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "dependency_snapshot_modules")
public class DependencySnapshotModuleEntity {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "snapshot_id", nullable = false)
    private DependencySnapshotEntity snapshot;

    @Column(name = "source_file", nullable = false, length = 512)
    private String sourceFile;

    @Column(name = "module_coordinates", length = 512)
    private String moduleCoordinates;

    @Column(nullable = false)
    private boolean complete;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "unresolved_json", nullable = false, columnDefinition = "jsonb")
    private String unresolvedJson = "[]";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "conflicts_json", nullable = false, columnDefinition = "jsonb")
    private String conflictsJson = "[]";

    @OneToMany(mappedBy = "module", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DependencySnapshotNodeEntity> nodes = new ArrayList<>();

    protected DependencySnapshotModuleEntity() {
    }

    public DependencySnapshotModuleEntity(
            String sourceFile,
            String moduleCoordinates,
            boolean complete,
            String unresolvedJson,
            String conflictsJson
    ) {
        this.id = UUID.randomUUID();
        this.sourceFile = sourceFile;
        this.moduleCoordinates = moduleCoordinates;
        this.complete = complete;
        this.unresolvedJson = unresolvedJson == null ? "[]" : unresolvedJson;
        this.conflictsJson = conflictsJson == null ? "[]" : conflictsJson;
    }

    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
    }

    void setSnapshot(DependencySnapshotEntity snapshot) {
        this.snapshot = snapshot;
    }

    public void addNode(DependencySnapshotNodeEntity node) {
        node.setModule(this);
        nodes.add(node);
    }

    public UUID getId() {
        return id;
    }

    public String getSourceFile() {
        return sourceFile;
    }

    public String getModuleCoordinates() {
        return moduleCoordinates;
    }

    public boolean isComplete() {
        return complete;
    }

    public String getUnresolvedJson() {
        return unresolvedJson;
    }

    public String getConflictsJson() {
        return conflictsJson;
    }

    public List<DependencySnapshotNodeEntity> getNodes() {
        return nodes;
    }
}
