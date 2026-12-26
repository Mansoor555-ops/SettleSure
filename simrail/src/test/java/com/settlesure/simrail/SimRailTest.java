package com.settlesure.simrail;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SimRailTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void processedResponseLostPersistsHiddenTruthAsSucceededWhileReturning504() throws Exception {
        String key = "RAIL-" + UUID.randomUUID();
        String body = """
                {
                  "railCorrelationKey": "%s",
                  "amountMinor": 15000,
                  "currency": "INR",
                  "destinationRef": "BENEF-SIM-1"
                }
                """.formatted(key);

        mockMvc.perform(post("/simrail/v1/payments")
                        .header("X-SimRail-Scenario", "PROCESSED_RESPONSE_LOST")
                        .header("X-SimRail-Seed", "42")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isGatewayTimeout());

        String hiddenTruth = jdbcClient.sql(
                        "SELECT hidden_truth_status FROM rail_transactions WHERE rail_correlation_key = :k")
                .param("k", key)
                .query(String.class)
                .single();
        assertThat(hiddenTruth).isEqualTo("SUCCEEDED");

        // Status query recovers the truth
        mockMvc.perform(get("/simrail/v1/payments/" + key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }
}
