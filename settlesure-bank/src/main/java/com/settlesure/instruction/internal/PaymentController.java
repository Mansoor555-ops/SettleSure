package com.settlesure.instruction.internal;

import com.settlesure.idempotency.api.IdempotencyConflictException;
import com.settlesure.instruction.api.InitiatePaymentCommand;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.instruction.api.PaymentNotFoundException;
import com.settlesure.ledger.api.InsufficientBalanceException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentInstructionService paymentService;

    public PaymentController(PaymentInstructionService paymentService) {
        this.paymentService = paymentService;
    }

    public record InitiatePaymentHttpRequest(
            String clientReference,
            String sourceAccountId,
            String destinationRef,
            long amountMinor,
            String currency
    ) {
    }

    @PostMapping
    public ResponseEntity<PaymentInstructionView> initiate(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "X-Actor-Id", defaultValue = "API_CLIENT") String actorId,
            @RequestBody InitiatePaymentHttpRequest request) {
        PaymentInstructionView view = paymentService.initiate(new InitiatePaymentCommand(
                idempotencyKey,
                request.clientReference(),
                request.sourceAccountId(),
                request.destinationRef(),
                request.amountMinor(),
                request.currency(),
                actorId
        ));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(view);
    }

    @GetMapping("/{paymentId}")
    public PaymentInstructionView getById(@PathVariable UUID paymentId) {
        return paymentService.getById(paymentId);
    }

    @PostMapping("/{paymentId}/cancel")
    public PaymentInstructionView cancel(
            @PathVariable UUID paymentId,
            @RequestHeader(value = "X-Actor-Id", defaultValue = "API_CLIENT") String actorId) {
        return paymentService.cancel(paymentId, actorId);
    }

    @ExceptionHandler(PaymentNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(PaymentNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler({IdempotencyConflictException.class, OptimisticLockingFailureException.class})
    public ResponseEntity<Map<String, String>> handleConflict(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler({InsufficientBalanceException.class, IllegalStateException.class, IllegalArgumentException.class})
    public ResponseEntity<Map<String, String>> handleUnprocessable(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("error", ex.getMessage()));
    }
}
