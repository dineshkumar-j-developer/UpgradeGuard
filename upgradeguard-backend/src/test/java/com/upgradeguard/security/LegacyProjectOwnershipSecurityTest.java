package com.upgradeguard.security;

import com.upgradeguard.common.exception.GlobalExceptionHandler;
import com.upgradeguard.common.exception.ProjectNotFoundException;
import com.upgradeguard.project.controller.ProjectController;
import com.upgradeguard.project.controller.ProjectV1Controller;
import com.upgradeguard.project.entity.Project;
import com.upgradeguard.project.repository.ProjectRepository;
import com.upgradeguard.project.service.ProjectOwnershipService;
import com.upgradeguard.project.service.ProjectService;
import com.upgradeguard.repository.controller.RepositoryConnectionController;
import com.upgradeguard.repository.entity.RepositoryConnection;
import com.upgradeguard.repository.repository.RepositoryConnectionRepository;
import com.upgradeguard.repository.service.RepositoryConnectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LegacyProjectOwnershipSecurityTest {

    private static final UUID USER_A_ID = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID USER_B_ID = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID PROJECT_B_ID = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final UUID PROJECT_A_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    private static final AuthenticatedUser USER_A = new AuthenticatedUser(
            USER_A_ID, "user-a@example.com", "hash-a", "User A", "USER", true
    );
    private static final AuthenticatedUser USER_B = new AuthenticatedUser(
            USER_B_ID, "user-b@example.com", "hash-b", "User B", "USER", true
    );

    private ProjectRepository projectRepository;
    private RepositoryConnectionRepository repositoryConnectionRepository;
    private ProjectService projectService;
    private RepositoryConnectionService repositoryConnectionService;
    private ProjectOwnershipService projectOwnershipService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        projectRepository = mock(ProjectRepository.class);
        repositoryConnectionRepository = mock(RepositoryConnectionRepository.class);
        projectService = new ProjectService(projectRepository);
        repositoryConnectionService = new RepositoryConnectionService(repositoryConnectionRepository, projectRepository);
        projectOwnershipService = new ProjectOwnershipService(projectRepository);

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ProjectController(projectService),
                        new RepositoryConnectionController(repositoryConnectionService),
                        new ProjectV1Controller(projectOwnershipService)
                )
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void userACannotRetrieveUserBProject() throws Exception {
        when(projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_A_ID))
                .thenReturn(Optional.empty());

        authenticate(USER_A);
        mockMvc.perform(get("/api/projects/{id}", PROJECT_B_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value("Project not found: " + PROJECT_B_ID));
    }

    @Test
    void userACannotUpdateUserBProject() throws Exception {
        when(projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_A_ID))
                .thenReturn(Optional.empty());

        authenticate(USER_A);
        mockMvc.perform(put("/api/projects/{id}", PROJECT_B_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hijacked\",\"description\":\"Nope\",\"repositoryUrl\":\"https://github.com/org/repo\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        verify(projectRepository, never()).save(any(Project.class));
    }

    @Test
    void userACannotDeleteUserBProject() throws Exception {
        when(projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_A_ID))
                .thenReturn(Optional.empty());

        authenticate(USER_A);
        mockMvc.perform(delete("/api/projects/{id}", PROJECT_B_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        verify(projectRepository, never()).delete(any(Project.class));
        verify(projectRepository, never()).save(any(Project.class));
    }

    @Test
    void userAListingReturnsOnlyOwnedProjects() throws Exception {
        Project projectA = projectWithId(PROJECT_A_ID, USER_A_ID, "Project A");
        when(projectRepository.findByOwnerUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(USER_A_ID))
                .thenReturn(List.of(projectA));

        authenticate(USER_A);
        mockMvc.perform(get("/api/projects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(PROJECT_A_ID.toString()))
                .andExpect(jsonPath("$[0].name").value("Project A"));

        verify(projectRepository, never()).findAll();
    }

    @Test
    void userACannotListUserBRepositories() throws Exception {
        when(projectRepository.existsByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_A_ID))
                .thenReturn(false);

        authenticate(USER_A);
        mockMvc.perform(get("/api/projects/{projectId}/repositories", PROJECT_B_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        verify(repositoryConnectionRepository, never()).findByProjectId(PROJECT_B_ID);
    }

    @Test
    void userACannotConnectRepositoryToUserBProject() throws Exception {
        when(projectRepository.existsByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_A_ID))
                .thenReturn(false);

        authenticate(USER_A);
        mockMvc.perform(post("/api/projects/{projectId}/repositories", PROJECT_B_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repositoryUrl\":\"https://github.com/org/repo\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        verify(repositoryConnectionRepository, never()).save(any(RepositoryConnection.class));
    }

    @Test
    void ownerCanRetrieveAndSoftDeleteOwnLegacyProject() {
        Project projectB = projectWithId(PROJECT_B_ID, USER_B_ID, "Project B");
        when(projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_B_ID))
                .thenReturn(Optional.of(projectB));
        when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

        assertEquals("Project B", projectService.getProjectById(USER_B_ID, PROJECT_B_ID).name());

        projectService.deleteProject(USER_B_ID, PROJECT_B_ID);
        assertNotNull(projectB.getDeletedAt());
        verify(projectRepository, never()).delete(any(Project.class));
    }

    @Test
    void serviceRejectsCrossUserAccessDirectly() {
        when(projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_A_ID))
                .thenReturn(Optional.empty());
        when(projectRepository.existsByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_B_ID, USER_A_ID))
                .thenReturn(false);

        assertThrows(ProjectNotFoundException.class, () -> projectService.getProjectById(USER_A_ID, PROJECT_B_ID));
        assertThrows(ProjectNotFoundException.class, () -> projectService.updateProject(USER_A_ID, PROJECT_B_ID, "X", "Y", null));
        assertThrows(ProjectNotFoundException.class, () -> projectService.deleteProject(USER_A_ID, PROJECT_B_ID));
        assertThrows(ProjectNotFoundException.class, () -> repositoryConnectionService.getRepositoriesByProject(USER_A_ID, PROJECT_B_ID));
        assertThrows(ProjectNotFoundException.class, () -> repositoryConnectionService.connectRepository(
                USER_A_ID, PROJECT_B_ID, "https://github.com/org/repo"
        ));
    }

    @Test
    void unauthenticatedRequestsRemainRejected() throws Exception {
        mockMvc.perform(get("/api/projects"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/projects/{id}", PROJECT_A_ID))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/projects/{id}", PROJECT_A_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Name\",\"description\":\"Desc\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/projects/{id}", PROJECT_A_ID))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/projects/{projectId}/repositories", PROJECT_A_ID))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/projects/{projectId}/repositories", PROJECT_A_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repositoryUrl\":\"https://github.com/org/repo\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void v1ProjectEndpointsRemainOperationalForOwnerAndRejectOtherUsers() throws Exception {
        Project projectA = projectWithId(PROJECT_A_ID, USER_A_ID, "V1 Project A");
        when(projectRepository.findByOwnerUserIdAndDeletedAtIsNull(any(UUID.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(projectA)));
        when(projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_A_ID, USER_A_ID))
                .thenReturn(Optional.of(projectA));
        when(projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(PROJECT_A_ID, USER_B_ID))
                .thenReturn(Optional.empty());

        authenticate(USER_A);
        mockMvc.perform(get("/api/v1/projects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(PROJECT_A_ID.toString()))
                .andExpect(jsonPath("$.data[0].name").value("V1 Project A"));

        mockMvc.perform(get("/api/v1/projects/{projectId}", PROJECT_A_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(PROJECT_A_ID.toString()));

        authenticate(USER_B);
        mockMvc.perform(get("/api/v1/projects/{projectId}", PROJECT_A_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    private static void authenticate(AuthenticatedUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities())
        );
    }

    private static Project projectWithId(UUID id, UUID ownerUserId, String name) {
        Project project = new Project(ownerUserId, name, "Description");
        try {
            Field idField = Project.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(project, id);
            return project;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
