package com.settlesure.ledger.internal;

import com.settlesure.ledger.api.CurrencyConfig;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.InsufficientBalanceException;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class JdbcLedgerService implements LedgerService {

    private static final Set<String> NON_NEGATIVE_ACCOUNTS = Set.of("2010", "2020", "2030", "2040");

    private final JdbcClient jdbcClient;

    public JdbcLedgerService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    @Transactional
    public UUID postJournal(PostJournalCommand command) {
        CurrencyConfig.of(command.currency());
        verifyZeroSum(command.lines());

        UUID newJournalId = UUID.randomUUID();
        int inserted = jdbcClient.sql("""
                INSERT INTO journal_entries (journal_id, idempotency_key, payment_id, currency, entry_type, description)
                VALUES (:journalId, :idempotencyKey, :paymentId, :currency, :entryType, :description)
                ON CONFLICT (idempotency_key) DO NOTHING
                """)
                .param("journalId", newJournalId)
                .param("idempotencyKey", command.idempotencyKey())
                .param("paymentId", command.paymentId())
                .param("currency", command.currency())
                .param("entryType", command.entryType())
                .param("description", command.description())
                .update();

        if (inserted == 0) {
            return jdbcClient.sql("SELECT journal_id FROM journal_entries WHERE idempotency_key = :idempotencyKey")
                    .param("idempotencyKey", command.idempotencyKey())
                    .query(UUID.class)
                    .single();
        }

        Map<AccountKey, Long> netDeltasByAccount = computeNetDeltas(command.lines(), command.currency());
        applyBalanceUpdatesInLockOrder(netDeltasByAccount, command.currency());
        insertJournalLines(newJournalId, command.lines());

        return newJournalId;
    }

    @Override
    @Transactional(readOnly = true)
    public long getBalanceMinor(String accountCode, String subAccountId, String currency) {
        return jdbcClient.sql("""
                SELECT COALESCE(
                    (SELECT balance_minor
                       FROM account_balances
                      WHERE account_code = :accountCode
                        AND sub_account_id = :subAccountId
                        AND currency = :currency),
                    0
                )
                """)
                .param("accountCode", accountCode)
                .param("subAccountId", subAccountId)
                .param("currency", currency)
                .query(Long.class)
                .single();
    }

    @Override
    @Transactional(readOnly = true)
    public long reconstructBalanceMinor(String accountCode, String subAccountId, String currency) {
        String normalBalance = jdbcClient.sql("""
                SELECT normal_balance FROM ledger_accounts WHERE account_code = :accountCode
                """)
                .param("accountCode", accountCode)
                .query(String.class)
                .single();

        return jdbcClient.sql("""
                SELECT COALESCE(SUM(
                    CASE
                        WHEN :normalBalance = 'DEBIT' AND jl.direction = 'DEBIT' THEN jl.amount_minor
                        WHEN :normalBalance = 'DEBIT' AND jl.direction = 'CREDIT' THEN -jl.amount_minor
                        WHEN :normalBalance = 'CREDIT' AND jl.direction = 'CREDIT' THEN jl.amount_minor
                        ELSE -jl.amount_minor
                    END
                ), 0)
                FROM journal_lines jl
                JOIN journal_entries je ON je.journal_id = jl.journal_id
                WHERE jl.account_code = :accountCode
                  AND jl.sub_account_id = :subAccountId
                  AND je.currency = :currency
                """)
                .param("normalBalance", normalBalance)
                .param("accountCode", accountCode)
                .param("subAccountId", subAccountId)
                .param("currency", currency)
                .query(Long.class)
                .single();
    }

    @Override
    @Transactional(readOnly = true)
    public long computeTrialBalanceDiffMinor(String currency) {
        return jdbcClient.sql("""
                SELECT COALESCE(SUM(
                    CASE WHEN jl.direction = 'DEBIT' THEN jl.amount_minor ELSE -jl.amount_minor END
                ), 0)
                FROM journal_lines jl
                JOIN journal_entries je ON je.journal_id = jl.journal_id
                WHERE je.currency = :currency
                """)
                .param("currency", currency)
                .query(Long.class)
                .single();
    }

    private void verifyZeroSum(List<JournalLineRequest> lines) {
        long debitSum = 0L;
        long creditSum = 0L;
        for (JournalLineRequest line : lines) {
            if (line.direction() == Direction.DEBIT) {
                debitSum = Math.addExact(debitSum, line.amountMinor());
            } else {
                creditSum = Math.addExact(creditSum, line.amountMinor());
            }
        }
        if (debitSum != creditSum) {
            throw new IllegalArgumentException(
                    "Unbalanced journal: DEBIT=" + debitSum + ", CREDIT=" + creditSum);
        }
    }

    private Map<AccountKey, Long> computeNetDeltas(List<JournalLineRequest> lines, String currency) {
        Map<AccountKey, Long> netDeltas = new HashMap<>();
        List<AccountKey> sortedKeys = lines.stream()
                .map(l -> new AccountKey(l.accountCode(), l.subAccountId()))
                .distinct()
                .sorted(Comparator.comparing(AccountKey::accountCode).thenComparing(AccountKey::subAccountId))
                .toList();

        // Lock rows in deterministic sorted order to prevent deadlocks across concurrent transactions.
        Map<String, String> normalBalances = new HashMap<>();
        for (AccountKey key : sortedKeys) {
            jdbcClient.sql("""
                    INSERT INTO account_balances (account_code, sub_account_id, currency, balance_minor)
                    VALUES (:accountCode, :subAccountId, :currency, 0)
                    ON CONFLICT (account_code, sub_account_id, currency) DO NOTHING
                    """)
                    .param("accountCode", key.accountCode())
                    .param("subAccountId", key.subAccountId())
                    .param("currency", currency)
                    .update();

            String normalBalance = jdbcClient.sql("""
                    SELECT la.normal_balance
                      FROM account_balances ab
                      JOIN ledger_accounts la ON la.account_code = ab.account_code
                     WHERE ab.account_code = :accountCode
                       AND ab.sub_account_id = :subAccountId
                       AND ab.currency = :currency
                       FOR UPDATE OF ab
                    """)
                    .param("accountCode", key.accountCode())
                    .param("subAccountId", key.subAccountId())
                    .param("currency", currency)
                    .query(String.class)
                    .single();

            normalBalances.put(key.accountCode(), normalBalance);
        }

        for (JournalLineRequest line : lines) {
            AccountKey key = new AccountKey(line.accountCode(), line.subAccountId());
            String normalBalance = normalBalances.get(line.accountCode());
            boolean isIncrease = line.direction().name().equals(normalBalance);
            long signedAmount = isIncrease ? line.amountMinor() : -line.amountMinor();
            netDeltas.merge(key, signedAmount, Math::addExact);
        }
        return netDeltas;
    }

    private void applyBalanceUpdatesInLockOrder(Map<AccountKey, Long> netDeltas, String currency) {
        List<AccountKey> sortedKeys = netDeltas.keySet().stream()
                .sorted(Comparator.comparing(AccountKey::accountCode).thenComparing(AccountKey::subAccountId))
                .toList();

        for (AccountKey key : sortedKeys) {
            long delta = netDeltas.get(key);
            if (delta == 0L) {
                continue;
            }
            long currentBalance = jdbcClient.sql("""
                    SELECT balance_minor
                      FROM account_balances
                     WHERE account_code = :accountCode
                       AND sub_account_id = :subAccountId
                       AND currency = :currency
                    """)
                    .param("accountCode", key.accountCode())
                    .param("subAccountId", key.subAccountId())
                    .param("currency", currency)
                    .query(Long.class)
                    .single();

            long newBalance = Math.addExact(currentBalance, delta);
            if (newBalance < 0 && NON_NEGATIVE_ACCOUNTS.contains(key.accountCode())) {
                throw new InsufficientBalanceException(
                        "Insufficient balance on " + key.accountCode() + "/" + key.subAccountId()
                                + ": current=" + currentBalance + ", delta=" + delta);
            }

            jdbcClient.sql("""
                    UPDATE account_balances
                       SET balance_minor = :newBalance,
                           updated_at = NOW()
                     WHERE account_code = :accountCode
                       AND sub_account_id = :subAccountId
                       AND currency = :currency
                    """)
                    .param("newBalance", newBalance)
                    .param("accountCode", key.accountCode())
                    .param("subAccountId", key.subAccountId())
                    .param("currency", currency)
                    .update();
        }
    }

    private void insertJournalLines(UUID journalId, List<JournalLineRequest> lines) {
        for (JournalLineRequest line : lines) {
            jdbcClient.sql("""
                    INSERT INTO journal_lines (line_id, journal_id, account_code, sub_account_id, direction, amount_minor)
                    VALUES (:lineId, :journalId, :accountCode, :subAccountId, :direction, :amountMinor)
                    """)
                    .param("lineId", UUID.randomUUID())
                    .param("journalId", journalId)
                    .param("accountCode", line.accountCode())
                    .param("subAccountId", line.subAccountId())
                    .param("direction", line.direction().name())
                    .param("amountMinor", line.amountMinor())
                    .update();
        }
    }

    private record AccountKey(String accountCode, String subAccountId) {
    }
}
