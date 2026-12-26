package com.settlesure.settlement.internal;

import com.settlesure.idempotency.api.IdempotencyService;
import com.settlesure.ledger.api.CurrencyConfig;
import com.settlesure.settlement.api.SettlementService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class JdbcSettlementService implements SettlementService {

    private final JdbcClient jdbcClient;
    private final IdempotencyService idempotencyService;

    public JdbcSettlementService(JdbcClient jdbcClient, IdempotencyService idempotencyService) {
        this.jdbcClient = jdbcClient;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public UUID importRailReportCsv(String csvContent, UUID supersedesBatchId) {
        String fileHash = idempotencyService.sha256(csvContent == null ? "" : csvContent);
        Optional<UUID> existing = jdbcClient.sql(
                        "SELECT batch_id FROM settlement_batches WHERE file_hash = :hash")
                .param("hash", fileHash)
                .query(UUID.class)
                .optional();
        if (existing.isPresent()) {
            return existing.get();
        }

        UUID batchId = UUID.randomUUID();
        List<ParsedRailRow> rows = new ArrayList<>();
        try {
            String[] lines = csvContent.strip().split("\\R");
            if (lines.length < 2 || !lines[0].trim().equals("rail_correlation_key,amount_minor,currency,rail_status")) {
                throw new IllegalArgumentException("Invalid CSV header");
            }
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.isEmpty()) continue;
                String[] cols = line.split(",");
                if (cols.length != 4) {
                    throw new IllegalArgumentException("Malformed CSV row at line " + (i + 1));
                }
                long amount = Long.parseLong(cols[1].trim());
                if (amount <= 0) {
                    throw new IllegalArgumentException("Non-positive amount at line " + (i + 1));
                }
                String currency = cols[2].trim();
                CurrencyConfig.of(currency);
                rows.add(new ParsedRailRow(cols[0].trim(), amount, currency, cols[3].trim()));
            }
        } catch (Exception ex) {
            jdbcClient.sql("""
                    INSERT INTO settlement_batches (batch_id, file_hash, status, supersedes_batch_id, error_message)
                    VALUES (:bid, :hash, 'PARSE_FAILED', :sup, :err)
                    """)
                    .param("bid", batchId)
                    .param("hash", fileHash)
                    .param("sup", supersedesBatchId)
                    .param("err", ex.getMessage())
                    .update();
            return batchId;
        }

        if (supersedesBatchId != null) {
            jdbcClient.sql("UPDATE settlement_batches SET status = 'SUPERSEDED' WHERE batch_id = :sup")
                    .param("sup", supersedesBatchId)
                    .update();
        }

        jdbcClient.sql("""
                INSERT INTO settlement_batches (batch_id, file_hash, status, supersedes_batch_id)
                VALUES (:bid, :hash, 'IMPORTED', :sup)
                """)
                .param("bid", batchId)
                .param("hash", fileHash)
                .param("sup", supersedesBatchId)
                .update();

        for (ParsedRailRow row : rows) {
            jdbcClient.sql("""
                    INSERT INTO settlement_records (record_id, batch_id, rail_correlation_key, amount_minor, currency, rail_status)
                    VALUES (:rid, :bid, :key, :amt, :cur, :st)
                    """)
                    .param("rid", UUID.randomUUID())
                    .param("bid", batchId)
                    .param("key", row.railCorrelationKey())
                    .param("amt", row.amountMinor())
                    .param("cur", row.currency())
                    .param("st", row.railStatus())
                    .update();
        }
        return batchId;
    }

    @Override
    @Transactional
    public int importNostroCsv(String csvContent) {
        String[] lines = csvContent.strip().split("\\R");
        if (lines.length < 2 || !lines[0].trim().equals("statement_ref,rail_correlation_key,amount_minor,currency,direction,batch_ref")) {
            throw new IllegalArgumentException("Invalid Nostro CSV header");
        }
        int inserted = 0;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] cols = line.split(",", -1);
            if (cols.length != 6) {
                throw new IllegalArgumentException("Malformed Nostro row at line " + (i + 1));
            }
            long amount = Long.parseLong(cols[2].trim());
            CurrencyConfig.of(cols[3].trim());
            inserted += jdbcClient.sql("""
                    INSERT INTO nostro_statements (
                        statement_id, statement_ref, rail_correlation_key, amount_minor, currency, direction, batch_ref
                    )
                    VALUES (:sid, :sref, :key, :amt, :cur, :dir, :bref)
                    ON CONFLICT (statement_ref) DO NOTHING
                    """)
                    .param("sid", UUID.randomUUID())
                    .param("sref", cols[0].trim())
                    .param("key", cols[1].trim().isEmpty() ? null : cols[1].trim())
                    .param("amt", amount)
                    .param("cur", cols[3].trim())
                    .param("dir", cols[4].trim())
                    .param("bref", cols[5].trim().isEmpty() ? null : cols[5].trim())
                    .update();
        }
        return inserted;
    }

    private record ParsedRailRow(String railCorrelationKey, long amountMinor, String currency, String railStatus) {
    }
}
