package com.putl.agentservice.controller;

import com.putl.agentservice.configuration.ManagedModelConfiguration;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import java.util.List;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class AdminModelConfigurationControllerTest {

    private final ManagedModelConfiguration config = mock(ManagedModelConfiguration.class);
    private final JwtUtil jwt = new JwtUtil("local-test-only-jwt-credential-32-bytes", "test");
    private final ModelCatalogService catalog = mock(ModelCatalogService.class);
    private final AdminModelConfigurationController controller = new AdminModelConfigurationController(config, jwt, catalog);

    @Test
    void requiresAnAdminAccessJwtInAdditionToInternalRoleHeaders() {
        var fakeHeaders = new MockHttpServletRequest();
        fakeHeaders.addHeader("X-User-Roles", "ROLE_ADMIN");
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> controller.list(fakeHeaders)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.list(request(jwt.generateAccessToken(Map.of("id", 7L, "roles", "ROLE_USER"))))).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> controller.list(request(jwt.generateRefreshToken(Map.of("id", 7L, "roles", "ROLE_ADMIN"))))).getStatusCode());
        verifyNoInteractions(config);
    }

    @Test
    void recordsTheVerifiedJwtSubject() {
        var update = new ManagedModelConfiguration.DefaultUpdate("openai", 0L);
        var caller = request(jwt.generateAccessToken(Map.of("id", 7L, "roles", "ROLE_ADMIN")));
        caller.addHeader("X-User-Id", "9");

        controller.updateDefault(update, caller);

        verify(config).saveDefault(update, "7");
    }

    @Test
    void previewsWithTemporaryCredentialAndDoesNotSave() {
        var settings = new AgentModelProperties.Provider();
        var response = new ModelCatalogService.Catalog("dynamic", List.of());
        when(config.catalogSettings("deepseek", 0L, "fixture-key")).thenReturn(settings);
        when(catalog.discoverForAdmin("deepseek", settings)).thenReturn(response);

        assertEquals(response, controller.queryModels("deepseek",
                new AdminModelConfigurationController.CatalogRequest(0L, "fixture-key"), admin()).getData());

        verify(config, never()).saveProvider(any(), any(), any());
    }

    @Test
    void rejectsModelsOutsideTheCurrentCredentialCatalog() {
        var settings = new AgentModelProperties.Provider();
        when(config.catalogSettings("deepseek", 0L, "fixture-key")).thenReturn(settings);
        when(catalog.discoverForAdmin("deepseek", settings)).thenReturn(new ModelCatalogService.Catalog("dynamic",
                List.of(new ModelCatalogService.Model("allowed", "Allowed", List.of(), "native", null))));
        var update = new ManagedModelConfiguration.ProviderUpdate(0L, true,
                new AgentModelProperties.Model("unlisted"), null, "fixture-key", false);

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, assertThrows(ResponseStatusException.class,
                () -> controller.updateProvider("deepseek", update, admin())).getStatusCode());
        verify(config, never()).saveProvider(any(), any(), any());
    }

    private MockHttpServletRequest admin() {
        return request(jwt.generateAccessToken(Map.of("id", 7L, "roles", "ROLE_ADMIN")));
    }

    private MockHttpServletRequest request(String token) {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }
}
