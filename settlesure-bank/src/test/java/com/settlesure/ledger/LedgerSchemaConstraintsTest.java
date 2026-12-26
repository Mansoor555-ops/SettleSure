package com.settlesure.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class LedgerSchemaConstraintsTest {

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void seedsAllNineCanonicalChartOfAccountsRows() {
        Integer count = jdbcClient.sql("SELECT COUNT(*) FROM ledger_accounts")
                .query(Integer.class)
                .single();
        assertThat(count).isEqualTo(9);
    }

    @Test
    void rejectsUnbalancedJournalAtCommitTime() {
        UUID journalId = UUID.randomUUID();
        String idemKey = "unbalanced-" + journalId;

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            jdbcClient.sql("""
                    INSERT INTO journal_entries (journal_id, idempotency_key, currency, entry_type, description)
                    VALUES (:jid, :idem, 'INR', 'TEST', 'Unbalanced test')
                    """)
                    .param("jid", journalId)
                    .param("idem", idemKey)
                    .update();

            jdbcClient.sql("""
                    INSERT INTO journal_lines (line_id, journal_id, account_code, sub_account_id, direction, amount_minor)
                    VALUES (:lid, :jid, '1010', 'DEFAULT', 'DEBIT', 1000)
                    """)
                    .param("lid", UUID.randomUUID())
                    .param("jid", journalId)
                    .update();

            jdbcClient.sql("""
                    INSERT INTO journal_lines (line_id, journal_id, account_code, sub_account_id, direction, amount_minor)
                    VALUES (:lid, :jid, '2010', 'CUST-1', 'CREDIT', 900)
                    """)
                    .param("lid", UUID.randomUUID())
                    .param("jid", journalId)
                    .update();
        }))
                .isInstanceOf(TransactionSystemException.class)
                .rootCause()
                .hasMessageContaining("unbalanced");
    }

    @Test
    void forbidsUpdatingOrDeletingPostedJournalEntry() {
        UUID journalId = UUID.randomUUID();
        String idemKey = "immutable-" + journalId;

        transactionTemplate.executeWithoutResult(status -> {
            jdbcClient.sql("""
                    INSERT INTO journal_entries (journal_id, idempotency_key, currency, entry_type, description)
                    VALUES (:jid, :idem, 'INR', 'TEST', 'Balanced test')
                    """)
                    .param("jid", journalId)
                    .param("idem", idemKey)
                    .update();

            jdbcClient.sql("""
                    INSERT INTO journal_lines (line_id, journal_id, account_code, sub_account_id, direction, amount_minor)
                    VALUES (:lid1, :jid, '1010', 'DEFAULT', 'DEBIT', 500),
                           (:lid2, :jid, '2010', 'CUST-IMMUTABLE', 'CREDIT', 500)
                    """)
                    .param("lid1", UUID.randomUUID())
                    .param("lid2", UUID.randomUUID())
                    .param("jid", journalId)
                    .update();
        });

        assertThatThrownBy(() -> jdbcClient.sql("UPDATE journal_entries SET description = 'tampered' WHERE journal_id = :jid")
                .param("jid", journalId)
                .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");

        assertThatThrownBy(() -> jdbcClient.sql("DELETE FROM journal_lines WHERE journal_id = :jid")
                .param("jid", journalId)
                .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void rejectsNegativeCustomerDepositBalance() {
        assertThatThrownBy(() -> jdbcClient.sql("""
                INSERT INTO account_balances (account_code, sub_account_id, currency, balance_minor)
                VALUES ('2010', 'CUST-NEG-TEST', 'INR', -1)
                ON CONFLICT (account_code, sub_account_id, currency) DO UPDATE SET balance_minor = -1
                """).update())
                .isInstanceOf(DataAccessException.class);
    }
}
