package com.settlesure.resolution.internal;

import com.settlesure.instruction.api.DispatchStatus;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.messaging.api.OutboxService;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class CrashRecoveryService {

    private final JdbcClient jdbcClient;
    private final OutboxService outboxService;
    private final PaymentInstructionService paymentService;

    public CrashRecoveryService(
            JdbcClient jdbcClient,
            OutboxService outboxService,
            PaymentInstructionService paymentService) {
        this.jdbcClient = jdbcClient;
        this.outboxService = outboxService;
        this.paymentService = paymentService;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public int recoverAfterCrash() {
        int outboxRecovered = outboxService.recoverStuckProcessing();

        List<UUID> stuckPayments = jdbcClient.sql("""
                SELECT DISTINCT payment_id
                  FROM dispatch_attempts
                 WHERE status = 'DISPATCH_PENDING'
                   AND dispatched_at < NOW() - INTERVAL '10 seconds'
                """)
                .query(UUID.class)
                .list();

        for (UUID paymentId : stuckPayments) {
            jdbcClient.sql("""
                    UPDATE dispatch_attempts
                       SET status = 'DISPATCH_TIMEOUT',
                           outcome_classification = 'CRASH_RECOVERED',
                           completed_at = NOW()
                     WHERE payment_id = :pid
                       AND status = 'DISPATCH_PENDING'
                    """)
                    .param("pid", paymentId)
                    .update();

            PaymentInstructionView view = paymentService.getById(paymentId);
            if (view.dispatchStatus() == DispatchStatus.DISPATCH_PENDING) {
                paymentService.transitionDispatch(paymentId, view.version(), DispatchStatus.DISPATCH_TIMEOUT);
            }
            outboxService.enqueue("STATUS_POLL", paymentId, "{}");
        }
        return outboxRecovered + stuckPayments.size();
    }
}
