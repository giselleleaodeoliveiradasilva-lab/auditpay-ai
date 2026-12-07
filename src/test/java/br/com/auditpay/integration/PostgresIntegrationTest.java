package br.com.auditpay.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A suíte de integração inteira ({@link TransactionIntegrationTest}) rodando contra um <b>PostgreSQL real</b>, o
 * banco de produção, em vez do H2. Prova o que o H2 só imita: as migrations, as constraints, a precisão de
 * {@code createdAt} e a corrida de requisições simultâneas com a mesma {@code Idempotency-Key}.
 * <p>
 * Precisa de Docker. Sem Docker, a classe é pulada (o CI tem Docker, então lá ela sempre roda).
 */
@Testcontainers(disabledWithoutDocker = true)
@Import(TransactionIntegrationTest.FakeAiConfig.class)
@DisplayName("Integração com PostgreSQL (Testcontainers)")
class PostgresIntegrationTest extends TransactionIntegrationTest {

    /** Mesma versão do docker-compose.yml. */
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Flyway flyway;

    @Test
    @DisplayName("roda de fato no PostgreSQL, com todas as migrations aplicadas")
    void runsOnPostgresWithAllMigrations() {
        assertThat(jdbc.queryForObject("SELECT version()", String.class)).startsWith("PostgreSQL 17");
        assertThat(Arrays.stream(flyway.info().applied()).map(MigrationInfo::getVersion).map(Object::toString))
                .containsExactly("1", "2", "3", "4");
    }
}
