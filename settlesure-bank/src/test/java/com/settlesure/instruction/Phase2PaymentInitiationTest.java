package com.settlesure.instruction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.SettlementStatus;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase2PaymentInitiationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private PaymentInstructionService paymentService;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    @WithMockUser(username = "op_vikram", roles = "OPERATOR")
    void initiatesIdempotentlyCancelsAndEnforcesLifecycleInvariants() throws Exception {
        String cust = "CUST-P2-" + UUID.randomUUID();
        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Seed 500 INR",
                List.of(
                        new JournalLineRequest("1010", "NOSTRO-P2", Direction.DEBIT, 50_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 50_000)
                )));

        String idemKey = "idem-p2-" + UUID.randomUUID();
        String clientRef = "REF-" + UUID.randomUUID();
        String body = """
                {
                  "clientReference": "%s",
                  "sourceAccountId": "%s",
                  "destinationRef": "BENEF-1",
                  "amountMinor": 12000,
                  "currency": "INR"
                }
                """.formatted(clientRef, cust);

        String resp1 = mockMvc.perform(post("/api/v1/payments")
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        JsonNode json1 = objectMapper.readTree(resp1);
        UUID paymentId = UUID.fromString(json1.get("paymentId").asText());
        assertThat(json1.get("instructionStatus").asText()).isEqualTo("ACCEPTED");
        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(38_000);

        // Retry with same Idempotency-Key -> same paymentId, no double debit
        String resp2 = mockMvc.perform(post("/api/v1/payments")
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(resp2).get("paymentId").asText()).isEqualTo(paymentId.toString());
        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(38_000);

        // Reuse same Idempotency-Key with different amount -> 409 Conflict
        String differentBody = body.replace("12000", "99999");
        mockMvc.perform(post("/api/v1/payments")
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(differentBody))
                .andExpect(status().isConflict());

        // Cross-dimension invariant: cannot settle when RailOutcomeStatus is UNKNOWN
        assertThatThrownBy(() -> paymentService.transitionSettlement(paymentId, 0L, SettlementStatus.SETTLED))
                .isInstanceOf(IllegalStateException.class);

        // Cancel before dispatch -> releases hold back to customer
        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/cancel"))
                .andExpect(status().isOk());

        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(50_000);
        Integer auditCount = jdbcClient.sql("SELECT COUNT(*) FROM audit_logs WHERE entity_id = :pid")
                .param("pid", paymentId.toString())
                .query(Integer.class)
                .single();
        assertThat(auditCount).isEqualTo(2);
    }
}
