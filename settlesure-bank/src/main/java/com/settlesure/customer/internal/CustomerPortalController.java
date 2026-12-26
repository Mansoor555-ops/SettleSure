package com.settlesure.customer.internal;

import com.settlesure.instruction.api.InitiatePaymentCommand;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.ledger.api.LedgerService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/customer")
public class CustomerPortalController {

    private final JdbcClient jdbcClient;
    private final LedgerService ledgerService;
    private final PaymentInstructionService paymentService;

    public CustomerPortalController(
            JdbcClient jdbcClient,
            LedgerService ledgerService,
            PaymentInstructionService paymentService) {
        this.jdbcClient = jdbcClient;
        this.ledgerService = ledgerService;
        this.paymentService = paymentService;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(Authentication auth) {
        String accountId = resolveLinkedAccount(auth.getName());
        long balanceMinor = ledgerService.getBalanceMinor("2010", accountId, "INR");

        List<Map<String, Object>> beneficiaries = jdbcClient.sql("""
                SELECT beneficiary_id, beneficiary_ref, display_name, bank_name
                  FROM beneficiaries
                 WHERE owner_account_id = :acct
                 ORDER BY created_at DESC
                """).param("acct", accountId).query().listOfRows();

        List<Map<String, Object>> transactions = jdbcClient.sql("""
                SELECT payment_id, client_reference, destination_ref, amount_minor, currency,
                       instruction_status, rail_outcome_status, settlement_status, created_at
                  FROM payment_instructions
                 WHERE source_account_id = :acct
                 ORDER BY created_at DESC
                 LIMIT 25
                """).param("acct", accountId).query().listOfRows();

        return Map.of(
                "username", auth.getName(),
                "accountId", accountId,
                "balanceMinor", balanceMinor,
                "beneficiaries", beneficiaries,
                "transactions", transactions
        );
    }

    @PostMapping("/beneficiaries")
    public Map<String, Object> addBeneficiary(@RequestBody Map<String, String> req, Authentication auth) {
        String accountId = resolveLinkedAccount(auth.getName());
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO beneficiaries (beneficiary_id, owner_account_id, beneficiary_ref, display_name, bank_name)
                VALUES (:id, :acct, :ref, :name, :bank)
                ON CONFLICT (owner_account_id, beneficiary_ref) DO NOTHING
                """)
                .param("id", id)
                .param("acct", accountId)
                .param("ref", req.get("beneficiaryRef"))
                .param("name", req.get("displayName"))
                .param("bank", req.get("bankName"))
                .update();
        return Map.of("beneficiaryId", id);
    }

    @PostMapping("/transfer")
    public PaymentInstructionView transfer(
            @RequestHeader("Idempotency-Key") String idemKey,
            @RequestBody Map<String, Object> req,
            Authentication auth) {
        String accountId = resolveLinkedAccount(auth.getName());
        return paymentService.initiate(new InitiatePaymentCommand(
                idemKey,
                (String) req.get("clientReference"),
                accountId,
                (String) req.get("destinationRef"),
                ((Number) req.get("amountMinor")).longValue(),
                "INR",
                auth.getName()
        ));
    }

    @GetMapping("/statement.csv")
    public ResponseEntity<String> downloadStatement(Authentication auth) {
        String accountId = resolveLinkedAccount(auth.getName());
        List<Map<String, Object>> rows = jdbcClient.sql("""
                SELECT je.posted_at, je.entry_type, je.description, jl.direction, jl.amount_minor, je.currency
                  FROM journal_lines jl
                  JOIN journal_entries je ON je.journal_id = jl.journal_id
                 WHERE jl.account_code = '2010'
                   AND jl.sub_account_id = :acct
                 ORDER BY je.posted_at DESC
                """).param("acct", accountId).query().listOfRows();

        StringBuilder csv = new StringBuilder("posted_at,entry_type,description,direction,amount_minor,currency\n");
        for (Map<String, Object> r : rows) {
            csv.append(r.get("posted_at")).append(',')
               .append(r.get("entry_type")).append(',')
               .append('"').append(String.valueOf(r.get("description")).replace("\"", "\"\"")).append('"').append(',')
               .append(r.get("direction")).append(',')
               .append(r.get("amount_minor")).append(',')
               .append(r.get("currency")).append('\n');
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + accountId + "-statement.csv")
                .contentType(MediaType.TEXT_PLAIN)
                .body(csv.toString());
    }

    private String resolveLinkedAccount(String username) {
        return jdbcClient.sql("SELECT COALESCE(linked_account_id, 'CUST-101') FROM bank_users WHERE username = :u")
                .param("u", username)
                .query(String.class)
                .single();
    }
}
