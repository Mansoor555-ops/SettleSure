package com.settlesure.security.internal;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(JdbcClient jdbcClient) {
        return username -> jdbcClient.sql("""
                SELECT username, password_hash, role
                  FROM bank_users
                 WHERE username = :u
                """)
                .param("u", username)
                .query((rs, rowNum) -> User.withUsername(rs.getString("username"))
                        .password(rs.getString("password_hash"))
                        .roles(rs.getString("role"))
                        .build())
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
    }

    @Bean
    public CommandLineRunner seedDefaultUsers(JdbcClient jdbcClient, PasswordEncoder encoder) {
        return args -> {
            String pw = encoder.encode("password");
            seedUser(jdbcClient, "cust_rahul", pw, "CUSTOMER", "CUST-101", "Rahul Sharma");
            seedUser(jdbcClient, "cust_ananya", pw, "CUSTOMER", "CUST-102", "Ananya Iyer");
            seedUser(jdbcClient, "op_vikram", pw, "OPERATOR", null, "Vikram Mehta (Ops)");
            seedUser(jdbcClient, "maker_alice", pw, "MAKER", null, "Alice Nair (Maker)");
            seedUser(jdbcClient, "checker_bob", pw, "CHECKER", null, "Bob Rao (Checker)");
        };
    }

    private void seedUser(
            JdbcClient jdbc, String username, String hash, String role, String acct, String name) {
        jdbc.sql("""
                INSERT INTO bank_users (username, password_hash, role, linked_account_id, full_name)
                VALUES (:u, :p, :r, :a, :n)
                ON CONFLICT (username) DO NOTHING
                """)
                .param("u", username)
                .param("p", hash)
                .param("r", role)
                .param("a", acct)
                .param("n", name)
                .update();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/banking.html", "/styles.css", "/app.js", "/banking.js", "/favicon.ico").permitAll()
                        .requestMatchers("/api/v1/webhooks/simrail").permitAll()
                        .requestMatchers("/api/v1/auth/**").permitAll()
                        .requestMatchers("/api/v1/customer/**").hasAnyRole("CUSTOMER", "OPERATOR")
                        .requestMatchers("/api/v1/ui/approvals/propose").hasAnyRole("MAKER", "OPERATOR")
                        .requestMatchers("/api/v1/ui/approvals/*/decide").hasRole("CHECKER")
                        .requestMatchers("/api/v1/ui/**", "/api/v1/monitoring/**").hasAnyRole("OPERATOR", "MAKER", "CHECKER")
                        .requestMatchers("/api/v1/payments/**").hasAnyRole("CUSTOMER", "OPERATOR")
                        .anyRequest().authenticated()
                )
                .httpBasic(basic -> {})
                .formLogin(form -> form
                        .loginProcessingUrl("/api/v1/auth/login")
                        .successHandler((req, res, auth) -> res.setStatus(HttpStatus.OK.value()))
                        .failureHandler((req, res, ex) -> res.setStatus(HttpStatus.UNAUTHORIZED.value()))
                )
                .logout(logout -> logout
                        .logoutUrl("/api/v1/auth/logout")
                        .logoutSuccessHandler((req, res, auth) -> res.setStatus(HttpStatus.OK.value()))
                );
        return http.build();
    }
}
