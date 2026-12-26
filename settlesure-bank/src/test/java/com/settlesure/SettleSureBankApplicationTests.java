package com.settlesure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class SettleSureBankApplicationTests {

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void contextLoadsAndConnectsToSettleSureSchema() {
        String currentSchema = jdbcClient.sql("SELECT current_schema()")
                .query(String.class)
                .single();

        assertThat(currentSchema).isEqualTo("settlesure");
    }
}
