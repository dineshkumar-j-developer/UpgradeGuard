package com.upgradeguard.dependency.persistence;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "dependency_snapshot_nodes")
public class DependencySnapshotNodeEntity {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "module_id", nullable = false)
    private DependencySnapshotModuleEntity module;

    @Column(name = "node_key", nullable = false, length = 512)
    private String nodeKey;

    @Column(name = "group_id", nullable = false, length = 255)
    private String groupId;

    @Column(name = "artifact_id", nullable = false, length = 255)
    private String artifactId;

    @Column(length = 120)
    private String version;

    @Column(length = 40)
    private String packaging;

    @Column(length = 80)
    private String classifier;

    @Column(length = 30)
    private String scope;

    @Column(name = "is_optional", nullable = false)
    private boolean optional;

    @Column(name = "is_direct", nullable = false)
    private boolean direct;

    @Column(nullable = false)
    private int depth;

    @Column(name = "is_resolved", nullable = false)
    private boolean resolved;

    @Column(name = "parent_node_key", length = 512)
    private String parentNodeKey;

    protected DependencySnapshotNodeEntity() {
    }

    public DependencySnapshotNodeEntity(
            String nodeKey,
            String groupId,
            String artifactId,
            String version,
            String packaging,
            String classifier,
            String scope,
            boolean optional,
            boolean direct,
            int depth,
            boolean resolved,
            String parentNodeKey
    ) {
        this.id = UUID.randomUUID();
        this.nodeKey = nodeKey;
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.version = version;
        this.packaging = packaging;
        this.classifier = classifier;
        this.scope = scope;
        this.optional = optional;
        this.direct = direct;
        this.depth = depth;
        this.resolved = resolved;
        this.parentNodeKey = parentNodeKey;
    }

    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
    }

    void setModule(DependencySnapshotModuleEntity module) {
        this.module = module;
    }

    public UUID getId() {
        return id;
    }

    public String getNodeKey() {
        return nodeKey;
    }

    public String getGroupId() {
        return groupId;
    }

    public String getArtifactId() {
        return artifactId;
    }

    public String getVersion() {
        return version;
    }

    public String getPackaging() {
        return packaging;
    }

    public String getClassifier() {
        return classifier;
    }

    public String getScope() {
        return scope;
    }

    public boolean isOptional() {
        return optional;
    }

    public boolean isDirect() {
        return direct;
    }

    public int getDepth() {
        return depth;
    }

    public boolean isResolved() {
        return resolved;
    }

    public String getParentNodeKey() {
        return parentNodeKey;
    }
}
