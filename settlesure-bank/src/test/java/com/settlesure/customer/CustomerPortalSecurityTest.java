package com.settlesure.customer;

import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerPortalSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LedgerService ledgerService;

    @Test
    @WithMockUser(username = "cust_rahul", roles = "CUSTOMER")
    void customerCanTransactAndDownloadStatementButIsBlockedFromOpsConsole() throws Exception {
        ledgerService.postJournal(new PostJournalCommand(
                "seed-v2-" + UUID.randomUUID(), null, "INR", "FUNDING", "V2 Seed",
                List.of(
                        new JournalLineRequest("1010", "DEFAULT", Direction.DEBIT, 50_000),
                        new JournalLineRequest("2010", "CUST-101", Direction.CREDIT, 50_000)
                )));

        mockMvc.perform(get("/api/v1/customer/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value("CUST-101"));

        mockMvc.perform(post("/api/v1/customer/beneficiaries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"beneficiaryRef":"BENEF-V2-%s","displayName":"Priya","bankName":"SBI"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/customer/transfer")
                        .header("Idempotency-Key", "cust-v2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientReference":"TX-V2-%s","destinationRef":"BENEF-SBI","amountMinor":5000}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceAccountId").value("CUST-101"));

        mockMvc.perform(get("/api/v1/customer/statement.csv"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("posted_at,entry_type")));

        // Customer MUST NOT access Bank Operations Console endpoints
        mockMvc.perform(get("/api/v1/ui/payments"))
                .andExpect(status().isForbidden());
    }
}
