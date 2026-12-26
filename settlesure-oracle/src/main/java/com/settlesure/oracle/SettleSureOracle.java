package com.settlesure.oracle;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;
import java.util.Map;

/**
 * Independent Test Oracle: compares SettleSure's authoritative ledger
 * (settlesure schema) against SimRail's hidden truth (simrail schema)
 * using the read-only oracle_ro PostgreSQL role.
 */
public class SettleSureOracle {

    private final JdbcClient oracleJdbc;

    public SettleSureOracle(JdbcClient oracleJdbc) {
        this.oracleJdbc = oracleJdbc;
    }

    public List<String> findDiscrepancies() {
        // 1. Verify global trial balance in settlesure.journal_lines is zero
        Long trialDiff = oracleJdbc.sql("""
                SELECT COALESCE(SUM(
                    CASE WHEN direction = 'DEBIT' THEN amount_minor ELSE -amount_minor END
                ), 0)
                FROM settlesure.journal_lines
                """)
                .query(Long.class)
                .single();

        if (trialDiff != 0L) {
            return List.of("Global trial balance non-zero: " + trialDiff);
        }

        // 2. Compare any confirmed bank payments that also have SimRail hidden truth
        return oracleJdbc.sql("""
                SELECT p.payment_id || ':' || p.rail_outcome_status || ' vs ' || r.hidden_truth_status AS mismatch
                  FROM settlesure.payment_instructions p
                  JOIN simrail.rail_transactions r
                    ON r.rail_correlation_key = p.rail_correlation_key
                 WHERE (p.rail_outcome_status = 'CONFIRMED_SUCCESS' AND r.hidden_truth_status <> 'SUCCEEDED')
                    OR (p.rail_outcome_status = 'CONFIRMED_FAILURE' AND r.hidden_truth_status = 'SUCCEEDED')
                """)
                .query(String.class)
                .list();
    }
}
