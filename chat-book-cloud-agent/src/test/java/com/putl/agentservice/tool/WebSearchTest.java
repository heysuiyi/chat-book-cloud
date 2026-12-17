package com.putl.agentservice.tool;

import com.putl.agentservice.api.http.WebSearchController;
import com.putl.agentservice.notebook.WritingPlanService;
import com.sun.net.httpserver.HttpServer;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class WebSearchTest {
    @Test void requiresConfiguration() {
        assertFalse(new WebSearch("", 500).configured());
        assertFalse(new WebSearch("file:///example", 500).configured());
        assertTrue(new WebSearch("https://example.org/search", 500).configured());
        assertThrows(IllegalStateException.class, () -> new WebSearch("", 500).search("topic"));
    }

    @Test void acceptsOnlyASingleBoundedQuery() {
        assertTrue(WebSearch.validQuery("城市绿道 公园"));
        assertFalse(WebSearch.validQuery(null));
        assertFalse(WebSearch.validQuery(" "));
        assertFalse(WebSearch.validQuery("标题\n一段正文"));
        assertFalse(WebSearch.validQuery("字".repeat(201)));
    }

    @Test void returnsSearchEvidenceAndHandlesProviderFailures() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var query = new AtomicReference<String>();
        server.createContext("/search", exchange -> {
            query.set(exchange.getRequestURI().getRawQuery());
            var bytes = """
                {"results":[{"title":"source","url":"https://example.org","content":"excerpt"},
                {"title":"bad","url":"javascript:alert(1)"}]}
                """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/limit", exchange -> { exchange.sendResponseHeaders(429, -1); exchange.close(); });
        server.createContext("/slow", exchange -> {
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            var authorization = org.mockito.Mockito.mock(WritingPlanService.class);
            var controller = new WebSearchController(authorization,
                    new WebSearch(base + "/search", 2000));
            var mvc = MockMvcBuilders.standaloneSetup(controller).build();
            UserContext.setUser(
                    UserInfo.builder().userId("17").build());
            try {
                mvc.perform(MockMvcRequestBuilders.post("/agent/tools/web-search")
                        .contentType("application/json").content("{\"sessionId\":8,\"query\":\"a&b\"}"))
                    .andExpect(MockMvcResultMatchers.status().isOk())
                    .andExpect(MockMvcResultMatchers.jsonPath("$.data[0].sourceType").value("SEARCH_SNIPPET"));
                org.mockito.Mockito.verify(authorization).requireOwnedSession(8, "17");
            } finally { UserContext.remove(); }
            var hits = new WebSearch(base + "/search", 2000).search("a&b");
            assertEquals("format=json&q=a%26b", query.get());
            assertEquals(java.util.List.of(new WebSearch.Hit("source","https://example.org","excerpt","SEARCH_SNIPPET")), hits);
            assertTrue(assertThrows(IllegalStateException.class, () -> new WebSearch(base + "/limit", 2000).search("a")).getMessage().contains("限流"));
            assertTrue(assertThrows(IllegalStateException.class, () -> new WebSearch(base + "/slow", 50).search("a")).getMessage().contains("超时"));
        } finally { server.stop(0); }
    }
}
