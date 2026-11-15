package financeflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Starts the whole app against a real PostgreSQL (Testcontainers): Flyway migrates, jOOQ connects. Skipped
 * automatically when Docker isn't available.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class ApplicationIT {

    @Autowired
    private DSLContext dsl;

    @Test
    void startsAndMigrates() {
        Number applied = (Number) dsl.fetchValue("select count(*) from flyway_schema_history where success");
        assertThat(applied.intValue()).isGreaterThanOrEqualTo(1);
    }
}
