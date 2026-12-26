package com.settlesure.security.internal;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final JdbcClient jdbcClient;

    public AuthController(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            return ResponseEntity.ok(Map.of("authenticated", false));
        }
        Map<String, Object> user = jdbcClient.sql("""
                SELECT username, role, linked_account_id, full_name
                  FROM bank_users
                 WHERE username = :u
                """)
                .param("u", auth.getName())
                .query()
                .singleRow();

        return ResponseEntity.ok(Map.of(
                "authenticated", true,
                "username", user.get("username"),
                "role", user.get("role"),
                "linkedAccountId", user.get("linked_account_id") == null ? "" : user.get("linked_account_id"),
                "fullName", user.get("full_name")
        ));
    }
}
