package financeflow.planning;

import static financeflow.ledger.schema.Tables.BOOKING;
import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/**
 * A category merge reaches planning through the ledger's port (WP-45): standing orders and financings are re-pointed
 * in the same transaction, and their next run books on the target.
 */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class CategoryMergeReferencesIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @Autowired
    private BookingGenerator generator;

    private long giro;
    private long alt;
    private long neu;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-04-20"));
        giro = account("Girokonto", "checking", "private");
        long mobil = expenseCategory("Mobilität", "variable");
        alt = subcategory("Kredit alt", "expense", mobil);
        neu = subcategory("Kredit", "expense", mobil);
    }

    @Test
    void nextRunsBookOnTheTarget() throws Exception {
        post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Parkplatz", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-05-01", "amount": 5000}""".formatted(giro, alt))
                .andExpect(status().isCreated());
        post("/api/financings", UUID.randomUUID(), """
                {"name": "Auto", "accountId": %d, "categoryId": %d, "principal": 120000, "interestRate": 0,
                 "installment": 10000, "firstDueDate": "2026-05-02"}""".formatted(giro, alt)).andExpect(status().isCreated());

        post("/api/categories/" + alt + "/merge", """
                {"targetId": %d, "dryRun": false}""".formatted(neu)).andExpect(status().isOk());

        clock.setToday(parse("2026-05-03"));
        generator.run();
        List<Long> categories = dsl.select(BOOKING.CATEGORY_ID).from(BOOKING).fetch(BOOKING.CATEGORY_ID);
        assertThat(categories).hasSize(2).containsOnly(neu);
    }
}
