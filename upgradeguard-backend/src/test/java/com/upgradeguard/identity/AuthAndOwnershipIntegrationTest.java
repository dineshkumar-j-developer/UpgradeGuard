package com.upgradeguard.identity;

import com.upgradeguard.common.exception.ProjectNotFoundException;
import com.upgradeguard.common.exception.UnauthorizedException;
import com.upgradeguard.identity.dto.AuthDtos.*;
import com.upgradeguard.identity.repository.AuditEventRepository;
import com.upgradeguard.identity.service.AuthService;
import com.upgradeguard.project.service.ProjectOwnershipService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class AuthAndOwnershipIntegrationTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private ProjectOwnershipService projectService;

    @Autowired
    private AuditEventRepository auditEventRepository;

    @Test
    void shouldRotateRefreshTokenAndRevokeFamilyOnReuse() {
        String email = "rot-" + UUID.randomUUID() + "@upgradeguard.dev";
        IssuedSession initial = authService.register(
                new RegisterRequest(email, "VeryStrongPassword!2026", "Rotation User"),
                "127.0.0.1"
        );

        // Missing Origin/Referer must be rejected (UG-SEC-006)
        assertThrows(com.upgradeguard.common.exception.ForbiddenException.class,
                () -> authService.refresh(initial.rawRefreshToken(), null, null));

        IssuedSession rotated = authService.refresh(initial.rawRefreshToken(), "http://localhost:5173", null);
        assertNotEquals(initial.rawRefreshToken(), rotated.rawRefreshToken());

        // Presenting the already-rotated token must trigger reuse detection and revoke the family
        assertThrows(UnauthorizedException.class,
                () -> authService.refresh(initial.rawRefreshToken(), "http://localhost:5173", null));

        // The valid rotated token from the same family must now also be revoked
        assertThrows(UnauthorizedException.class,
                () -> authService.refresh(rotated.rawRefreshToken(), "http://localhost:5173", null));

        boolean reuseAudited = auditEventRepository.findAll().stream()
                .anyMatch(e -> "REFRESH_TOKEN_REUSE_DETECTED".equals(e.getEventType())
                        && initial.response().user().id().equals(e.getActorUserId()));
        assertTrue(reuseAudited);
    }

    @Test
    void shouldPreventCrossUserProjectAccessIdor() {
        IssuedSession userA = authService.register(
                new RegisterRequest("a-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "User A"),
                "127.0.0.1"
        );
        IssuedSession userB = authService.register(
                new RegisterRequest("b-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "User B"),
                "127.0.0.1"
        );

        var projectA = projectService.createProject(userA.response().user().id(), "User A Project", "Private");
        UUID userBId = userB.response().user().id();

        assertThrows(ProjectNotFoundException.class,
                () -> projectService.getProject(userBId, projectA.id()));
        assertThrows(ProjectNotFoundException.class,
                () -> projectService.deleteProject(userBId, projectA.id()));
    }
}
