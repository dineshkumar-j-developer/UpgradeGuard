package com.upgradeguard.dependency.persistence;

import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.dependency.graph.MavenResolverConfiguration;
import com.upgradeguard.identity.dto.AuthDtos.IssuedSession;
import com.upgradeguard.identity.dto.AuthDtos.RegisterRequest;
import com.upgradeguard.identity.service.AuthService;
import com.upgradeguard.project.service.ProjectOwnershipService;
import com.upgradeguard.repository.entity.RepositoryConnection;
import com.upgradeguard.repository.repository.RepositoryConnectionRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class DependencySnapshotPersistenceIntegrationTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private ProjectOwnershipService projectService;

    @Autowired
    private RepositoryConnectionRepository repositoryConnectionRepository;

    @Autowired
    private MavenSnapshotService snapshotService;

    @TempDir
    Path tempRepo;

    @Test
    void shouldPersistAndRetrieveSnapshotAndEnforceOwnership() throws Exception {
        IssuedSession userA = authService.register(
                new RegisterRequest("snap-a-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "Snap A"),
                "127.0.0.1"
        );
        IssuedSession userB = authService.register(
                new RegisterRequest("snap-b-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "Snap B"),
                "127.0.0.1"
        );

        var projectA = projectService.createProject(userA.response().user().id(), "Snap Project", "Test");
        RepositoryConnection repoA = repositoryConnectionRepository.save(new RepositoryConnection(
                projectA.id(),
                "https://github.com/example/maven-sample",
                "GITHUB"
        ));

        String singlePom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>sample-app</artifactId>
                    <version>1.0.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.example</groupId>
                            <artifactId>missing-lib</artifactId>
                            <version>9.9.9</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        var detail = snapshotService.analyzeBuildFilesAndPersist(
                userA.response().user().id(),
                repoA.getId(),
                "abc123def456",
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, singlePom)),
                MavenResolverConfiguration.offline(tempRepo)
        );

        assertNotNull(detail.id());
        assertEquals("PARTIAL", detail.status());
        assertFalse(detail.complete());
        assertEquals(1, detail.modules().size());

        var list = snapshotService.listSnapshots(userA.response().user().id(), repoA.getId());
        assertEquals(1, list.size());

        var fetched = snapshotService.getSnapshot(userA.response().user().id(), repoA.getId(), detail.id());
        assertEquals(detail.id(), fetched.id());

        UUID userBId = userB.response().user().id();
        assertThrows(ResourceNotFoundException.class,
                () -> snapshotService.listSnapshots(userBId, repoA.getId()));
        assertThrows(ResourceNotFoundException.class,
                () -> snapshotService.getSnapshot(userBId, repoA.getId(), detail.id()));
    }
}
