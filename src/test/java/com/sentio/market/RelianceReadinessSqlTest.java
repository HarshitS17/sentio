package com.sentio.market;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class RelianceReadinessSqlTest {
    @Test
    void readOnlyReportReturnsUnavailableRatherThanInventedCoverage() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").load().migrate();
            String sql = Files.readString(Path.of("scripts/reliance-readiness.sql"));
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(),
                    postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement();
                 var result = statement.executeQuery(sql)) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString("symbol")).isEqualTo("RELIANCE");
                assertThat(result.getLong("stored_bars")).isZero();
                assertThat(result.getDate("first_session")).isNull();
                assertThat(result.getString("research_gate")).startsWith("UNAVAILABLE");
            }
        }
    }
}
