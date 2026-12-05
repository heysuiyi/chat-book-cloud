package com.putl.agentservice.controller;

import com.putl.agentservice.configuration.channel.ChannelAdministration;
import com.putl.agentservice.configuration.channel.ChannelManagementCommands;
import com.putl.agentservice.configuration.channel.ChannelVerification;
import com.putl.agentservice.configuration.channel.LegacyModelMigration;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ChannelManagementControllerTest {
    private final ChannelAdministration administration = mock(ChannelAdministration.class);
    private final ChannelVerification verification = mock(ChannelVerification.class);
    private final LegacyModelMigration migration = mock(LegacyModelMigration.class);
    private final JwtUtil jwt = new JwtUtil("local-test-only-jwt-credential-32-bytes", "test");
    private final ChannelManagementController controller = new ChannelManagementController(administration, verification, migration, jwt);

    @Test
    void requiresAnAdminAccessJwtInAdditionToInternalRoleHeaders() {
        var headers = new MockHttpServletRequest();
        headers.addHeader("X-User-Roles", "ROLE_ADMIN");
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> controller.directory(headers)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.directory(request(jwt.generateAccessToken(Map.of("id", 7L, "roles", "ROLE_USER"))))).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> controller.directory(request(jwt.generateRefreshToken(Map.of("id", 7L, "roles", "ROLE_ADMIN"))))).getStatusCode());
        verifyNoInteractions(administration);
    }

    @Test
    void cutoverAndChannelTestsUseTheVerifiedJwtSubject() {
        var caller = request(jwt.generateAccessToken(Map.of("id", 7L, "roles", "ROLE_ADMIN")));
        caller.addHeader("X-User-Id", "9");
        controller.activate(new ChannelManagementCommands.Revision(5), caller);
        controller.test(1, 2, caller);

        verify(migration).activate(5, "7");
        verify(verification).test(1, 2, "7");
    }

    private MockHttpServletRequest request(String token) {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }
}
