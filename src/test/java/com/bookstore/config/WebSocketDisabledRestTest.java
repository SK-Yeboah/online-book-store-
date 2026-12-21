package com.bookstore.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("REST operations when WebSocket is disabled")
class WebSocketDisabledRestTest {

    @Autowired ApplicationContext applicationContext;
    @Autowired MockMvc mockMvc;

    @Test
    @DisplayName("WebSocket beans stay absent and RabbitMQ credentials are not required")
    void websocketInfrastructureIsDisabled() {
        assertThat(applicationContext.getBeansOfType(WebSocketConfig.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(WebSocketRelayProperties.class)).isEmpty();
        assertThat(applicationContext.getEnvironment().getProperty("bookstore.websocket.enabled"))
                .isEqualTo("false");
    }

    @Test
    @DisplayName("public catalog remains available")
    void catalogRemainsAvailable() throws Exception {
        mockMvc.perform(get("/api/books"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("health remains available")
    void healthRemainsAvailable() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("notification history still requires authentication")
    void notificationHistoryStillRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/notifications"))
                .andExpect(status().isUnauthorized());
    }
}
