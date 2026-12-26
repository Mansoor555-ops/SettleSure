package com.settlesure.idempotency.internal;

import com.settlesure.idempotency.api.IdempotencyConflictException;
import com.settlesure.idempotency.api.IdempotencyService;
import com.settlesure.idempotency.api.IdempotentResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

@Service
public class JdbcIdempotencyService implements IdempotencyService {

    private final JdbcClient jdbcClient;

    public JdbcIdempotencyService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Optional<IdempotentResponse> findExisting(String scope, String key, String payloadHash) {
        return jdbcClient.sql("""
                SELECT payload_hash, response_status, response_body
                  FROM idempotency_keys
                 WHERE scope = :scope
                   AND idempotency_key = :key
                """)
                .param("scope", scope)
                .param("key", key)
                .query((rs, rowNum) -> {
                    String storedHash = rs.getString("payload_hash");
                    if (!storedHash.equals(payloadHash)) {
                        throw new IdempotencyConflictException(
                                "Idempotency key '" + key + "' already used with a different payload");
                    }
                    return new IdempotentResponse(rs.getInt("response_status"), rs.getString("response_body"));
                })
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(String scope, String key, String payloadHash, int statusCode, String responseBody) {
        jdbcClient.sql("""
                INSERT INTO idempotency_keys (scope, idempotency_key, payload_hash, response_status, response_body)
                VALUES (:scope, :key, :payloadHash, :statusCode, :responseBody)
                """)
                .param("scope", scope)
                .param("key", key)
                .param("payloadHash", payloadHash)
                .param("statusCode", statusCode)
                .param("responseBody", responseBody)
                .update();
    }

    @Override
    public String sha256(String canonicalPayload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonicalPayload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
