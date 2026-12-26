package com.settlesure.dispatch;

import com.settlesure.instruction.api.*;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import com.settlesure.messaging.api.OutboxService;
import com.settlesure.rail.api.RailDispatchResult;
import com.settlesure.rail.api.RailDispatchResult.Classification;
import com.settlesure.rail.api.SimRailClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class Phase3OutboxDispatchTest {

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private PaymentInstructionService paymentService;

    @Autowired
    private OutboxService outboxService;

    @MockitoBean
    private SimRailClient simRailClient;

    @Test
    void outboxDispatchesAcceptedPaymentAndHandlesTimeoutSafely() {
        String cust = "CUST-P3-" + UUID.randomUUID();
        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Seed",
                List.of(
                        new JournalLineRequest("1010", "NOSTRO-P3", Direction.DEBIT, 50_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 50_000)
                )));

        when(simRailClient.sendPayment(anyString(), anyLong(), anyString(), anyString()))
                .thenReturn(new RailDispatchResult(Classification.TIMEOUT, null, "{\"error\":\"timeout\"}"));

        PaymentInstructionView created = paymentService.initiate(new InitiatePaymentCommand(
                "idem-p3-" + UUID.randomUUID(),
                "REF-P3-" + UUID.randomUUID(),
                cust,
                "BENEF-P3",
                10_000,
                "INR",
                "TEST_USER"));

        int processed = outboxService.pollAndProcessBatch(10);
        assertThat(processed).isGreaterThanOrEqualTo(1);

        PaymentInstructionView afterDispatch = paymentService.getById(created.paymentId());
        assertThat(afterDispatch.dispatchStatus()).isEqualTo(DispatchStatus.DISPATCH_TIMEOUT);
        assertThat(afterDispatch.railOutcomeStatus()).isEqualTo(RailOutcomeStatus.UNKNOWN);
        // Critical invariant: no premature refund on timeout!
        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(40_000);
    }
}
