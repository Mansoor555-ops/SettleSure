package com.settlesure.ledger;

import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.InsufficientBalanceException;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class LedgerServiceTest {

    @Autowired
    private LedgerService ledgerService;

    @Test
    void postsFullPaymentLifecycleAndReconstructsBalances() {
        String cust = "CUST-" + UUID.randomUUID();
        String nostroSub = "NOSTRO-" + UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        // 1. Seed customer deposit: DR 1010 Nostro / CR 2010 Customer (50,000 paise = 500.00 INR)
        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Initial deposit",
                List.of(
                        new JournalLineRequest("1010", nostroSub, Direction.DEBIT, 50_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 50_000)
                )));

        // 2. Reserve funds for payment: DR 2010 Customer / CR 2020 Hold (15,000 paise)
        ledgerService.postJournal(new PostJournalCommand(
                "reserve-" + paymentId, paymentId, "INR", "RESERVE_HOLD", "Payment hold",
                List.of(
                        new JournalLineRequest("2010", cust, Direction.DEBIT, 15_000),
                        new JournalLineRequest("2020", "DEFAULT", Direction.CREDIT, 15_000)
                )));

        // 3. Confirm payment success: DR 2020 Hold / CR 2030 Payable to Rail (15,000 paise)
        ledgerService.postJournal(new PostJournalCommand(
                "confirm-" + paymentId, paymentId, "INR", "CONFIRM_SUCCESS", "Rail confirmed",
                List.of(
                        new JournalLineRequest("2020", "DEFAULT", Direction.DEBIT, 15_000),
                        new JournalLineRequest("2030", "DEFAULT", Direction.CREDIT, 15_000)
                )));

        // 4. Nostro settled: DR 2030 Payable to Rail / CR 1010 Nostro (15,000 paise)
        ledgerService.postJournal(new PostJournalCommand(
                "settle-" + paymentId, paymentId, "INR", "NOSTRO_SETTLE", "Nostro settled",
                List.of(
                        new JournalLineRequest("2030", "DEFAULT", Direction.DEBIT, 15_000),
                        new JournalLineRequest("1010", nostroSub, Direction.CREDIT, 15_000)
                )));

        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(35_000);
        assertThat(ledgerService.reconstructBalanceMinor("2010", cust, "INR")).isEqualTo(35_000);
        assertThat(ledgerService.getBalanceMinor("1010", nostroSub, "INR")).isEqualTo(35_000);
        assertThat(ledgerService.reconstructBalanceMinor("1010", nostroSub, "INR")).isEqualTo(35_000);
        assertThat(ledgerService.computeTrialBalanceDiffMinor("INR")).isZero();
    }

    @Test
    void postingWithSameIdempotencyKeyIsIdempotent() {
        String cust = "CUST-IDEM-" + UUID.randomUUID();
        String key = "idem-" + UUID.randomUUID();

        PostJournalCommand cmd = new PostJournalCommand(
                key, null, "INR", "FUNDING", "Idempotent funding",
                List.of(
                        new JournalLineRequest("1010", "NOSTRO-IDEM", Direction.DEBIT, 10_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 10_000)
                ));

        UUID firstId = ledgerService.postJournal(cmd);
        UUID secondId = ledgerService.postJournal(cmd);

        assertThat(secondId).isEqualTo(firstId);
        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(10_000);
        assertThat(ledgerService.reconstructBalanceMinor("2010", cust, "INR")).isEqualTo(10_000);
    }

    @Test
    void rejectsOverdraftOnCustomerDeposits() {
        String cust = "CUST-OD-" + UUID.randomUUID();

        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Deposit 50 INR",
                List.of(
                        new JournalLineRequest("1010", "NOSTRO-OD", Direction.DEBIT, 5_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 5_000)
                )));

        assertThatThrownBy(() -> ledgerService.postJournal(new PostJournalCommand(
                "overdraft-" + cust, UUID.randomUUID(), "INR", "RESERVE_HOLD", "Attempt 60 INR",
                List.of(
                        new JournalLineRequest("2010", cust, Direction.DEBIT, 6_000),
                        new JournalLineRequest("2020", "DEFAULT", Direction.CREDIT, 6_000)
                ))))
                .isInstanceOf(InsufficientBalanceException.class);

        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(5_000);
    }

    @Test
    void concurrentDebitsNeverOverdraftCustomerAccount() throws Exception {
        String cust = "CUST-CONC-" + UUID.randomUUID();
        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Deposit 100 INR",
                List.of(
                        new JournalLineRequest("1010", "NOSTRO-CONC", Direction.DEBIT, 10_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 10_000)
                )));

        int threads = 10;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger insufficientFailures = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        ledgerService.postJournal(new PostJournalCommand(
                                "conc-" + cust + "-" + idx,
                                UUID.randomUUID(),
                                "INR",
                                "RESERVE_HOLD",
                                "Concurrent debit 30 INR",
                                List.of(
                                        new JournalLineRequest("2010", cust, Direction.DEBIT, 3_000),
                                        new JournalLineRequest("2020", "DEFAULT", Direction.CREDIT, 3_000)
                                )));
                        successes.incrementAndGet();
                    } catch (InsufficientBalanceException expected) {
                        insufficientFailures.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        // Out of 10,000 paise, at most 3 debits of 3,000 paise can succeed -> 1,000 paise left
        assertThat(successes.get()).isEqualTo(3);
        assertThat(insufficientFailures.get()).isEqualTo(7);
        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(1_000);
        assertThat(ledgerService.reconstructBalanceMinor("2010", cust, "INR")).isEqualTo(1_000);
        assertThat(ledgerService.computeTrialBalanceDiffMinor("INR")).isZero();
    }
}
