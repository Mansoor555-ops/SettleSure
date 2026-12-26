package com.settlesure.oracle;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

class OracleVerificationTest {

    @Test
    void oracleConnectsReadOnlyToBothSchemasAndFindsZeroDiscrepancies() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:postgresql://localhost:5432/settlesure_test",
                "oracle_ro",
                "oracle_dev_pw");
        SettleSureOracle oracle = new SettleSureOracle(JdbcClient.create(ds));

        assertThat(oracle.findDiscrepancies()).isEmpty();
    }
}
