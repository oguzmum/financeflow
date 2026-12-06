package financeflow;

import static financeflow.ledger.schema.Tables.BOOKING;
import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.planning.BookingGenerator;
import financeflow.planning.TestClock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/**
 * The capture toggle (WP-53, PLAN-2026-12 Q18-Q20) in both states, through the API: off refuses every booking write
 * and books no standing order or financing, on books from the day it was switched on, never the months before.
 */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class CaptureToggleIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @Autowired
    private BookingGenerator generator;

    private long giro;
    private long wohnen;
    private long kredit;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-05-10"));
        giro = account("Girokonto", "checking", "private");
        wohnen = expenseCategory("Wohnen", "fixed");
        kredit = subcategory("Kredit", "expense", expenseCategory("Mobilität", "fixed"));
    }

    // --- the switch --------------------------------------------------------------------------------------------------

    @Test
    void switchIsReadThroughSystemInfoAndOnCountsFromToday() throws Exception {
        captureOff();
        get("/api/system/info")
                .andExpect(jsonPath("$.capture.enabled").value(false))
                .andExpect(jsonPath("$.capture.enabledSince").doesNotExist());

        put("/api/system/capture", """
                {"enabled": true}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.enabledSince").value("2026-05-10"));

        // switching on again keeps the first day
        clock.setToday(parse("2026-05-12"));
        put("/api/system/capture", """
                {"enabled": true}""").andExpect(jsonPath("$.enabledSince").value("2026-05-10"));
        get("/api/system/info").andExpect(jsonPath("$.capture.enabledSince").value("2026-05-10"));

        put("/api/system/capture", """
                {"enabled": false}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.enabledSince").doesNotExist());
        assertProblem(put("/api/system/capture", "{}"), 400, "VALIDATION");
    }

    // --- bookings ----------------------------------------------------------------------------------------------------

    @Test
    void offRefusesCaptureEditDeleteAndCorrections() throws Exception {
        long booking = expense("2026-05-01", 1_000, giro, wohnen, "Miete");
        captureOff();

        assertProblem(post("/api/bookings", UUID.randomUUID(), """
                        {"kind": "expense", "date": "2026-05-02", "amount": 500, "accountId": %d, "categoryId": %d}""".formatted(giro, wohnen)), 409, "CAPTURE_DISABLED");
        assertProblem(put("/api/bookings/" + booking, """
                        {"kind": "expense", "date": "2026-05-01", "amount": 2000, "accountId": %d, "categoryId": %d}""".formatted(giro, wohnen)), 409, "CAPTURE_DISABLED");
        assertProblem(delete("/api/bookings/" + booking), 409, "CAPTURE_DISABLED");
        assertProblem(
                post("/api/accounts/" + giro + "/balance-corrections", UUID.randomUUID(), """
                        {"date": "2026-05-10", "realBalance": 0}"""),
                409,
                "CAPTURE_DISABLED");

        // nothing changed, reading still works
        get("/api/bookings/" + booking).andExpect(jsonPath("$.amount").value(1_000));
        get("/api/bookings").andExpect(jsonPath("$.items.length()").value(1));
        get("/api/accounts/" + giro).andExpect(jsonPath("$.balance").value(-1_000));
    }

    @Test
    void offKeepsMasterDataAndCategoryRestructuring() throws Exception {
        long booking = expense("2026-05-01", 1_000, giro, wohnen, "Miete");
        captureOff();

        long other = expenseCategory("Haushalt", "variable");
        account("Tagesgeld", "savings", "private");
        // the split tool (WP-45) is category management (Q21), not capture
        post("/api/bookings/reassign-category", """
                {"bookingIds": [%d], "targetCategoryId": %d, "dryRun": false}""".formatted(booking, other)).andExpect(status().isOk());
        get("/api/bookings/" + booking).andExpect(jsonPath("$.category.main").value("Haushalt"));
    }

    @Test
    void onBehavesAsBefore() throws Exception {
        long booking = expense("2026-05-01", 1_000, giro, wohnen, "Miete");
        put("/api/bookings/" + booking, """
                {"kind": "expense", "date": "2026-05-01", "amount": 2000, "accountId": %d, "categoryId": %d}""".formatted(giro, wohnen)).andExpect(status().isOk());
        delete("/api/bookings/" + booking).andExpect(status().isNoContent());
    }

    // --- standing orders ---------------------------------------------------------------------------------------------

    @Test
    void offBooksNoStandingOrderAndShowsTheDueDatesUpToTodayAsNotBooked() throws Exception {
        captureOff();
        long rent = rent("2026-05-10"); // due today

        get("/api/standing-orders/" + rent)
                .andExpect(jsonPath("$.recent[0].dueDate").value("2026-05-10"))
                .andExpect(jsonPath("$.recent[0].status").value("not_booked"))
                .andExpect(jsonPath("$.upcoming[*].status").value(everyItem(is("planned"))));

        clock.setToday(parse("2026-08-20"));
        generator.run();
        assertThat(bookingDates()).isEmpty();
        get("/api/standing-orders/" + rent)
                .andExpect(jsonPath("$.recent[*].status").value(everyItem(is("not_booked"))))
                .andExpect(jsonPath("$.upcoming[0].dueDate").value("2026-09-10"))
                .andExpect(jsonPath("$.upcoming[0].status").value("planned"));

        // Q19: the occurrence buttons are gone, the API refuses them too
        assertProblem(
                put("/api/standing-orders/" + rent + "/occurrences/2026-09-10/skip", ""), 409, "CAPTURE_DISABLED");
        assertProblem(delete("/api/standing-orders/" + rent + "/occurrences/2026-09-10/skip"), 409, "CAPTURE_DISABLED");
    }

    @Test
    void switchingOnBooksFromThatDayNeverTheMonthsBefore() throws Exception {
        captureOff();
        long rent = rent("2026-05-10");
        clock.setToday(parse("2026-08-10"));
        generator.run();

        // May to July came from Money Manager; August is due today and is booked right after the switch
        put("/api/system/capture", """
                {"enabled": true}""").andExpect(status().isOk());
        assertThat(bookingDates()).containsExactly(parse("2026-08-10"));
        get("/api/standing-orders/" + rent)
                .andExpect(jsonPath("$.bookFrom").value("2026-08-10"))
                .andExpect(jsonPath("$.recent[*].status")
                        .value(contains("booked", "not_booked", "not_booked", "not_booked")));

        clock.setToday(parse("2026-10-15"));
        generator.run();
        assertThat(bookingDates()).containsExactly(parse("2026-08-10"), parse("2026-09-10"), parse("2026-10-10"));

        // off again: nothing new, the bookings made meanwhile stay
        put("/api/system/capture", """
                {"enabled": false}""").andExpect(status().isOk());
        clock.setToday(parse("2026-12-15"));
        generator.run();
        assertThat(bookingDates()).hasSize(3);
    }

    // --- financings --------------------------------------------------------------------------------------------------

    @Test
    void offBooksNoFinancingPaymentAndSwitchingOnStartsThatDay() throws Exception {
        captureOff();
        long car = id(post("/api/financings", UUID.randomUUID(), """
                {"name": "Auto", "accountId": %d, "categoryId": %d, "principal": 2400000, "interestRate": 4.99,
                 "installment": 29900, "firstDueDate": "2026-05-10"}""".formatted(giro, kredit))
                .andExpect(status().isCreated()));
        clock.setToday(parse("2026-07-20"));
        generator.run();
        assertThat(bookingDates()).isEmpty();
        assertProblem(
                put("/api/financings/" + car + "/payments/2026-08-10/installment/skip", ""), 409, "CAPTURE_DISABLED");

        // the plan figures don't depend on the switch: the debt goes down with every payment, booked or not
        get("/api/financings/" + car + "/schedule")
                .andExpect(jsonPath("$[0].dueDate").value("2026-05-10"))
                .andExpect(jsonPath("$[0].status").value("not_booked"))
                .andExpect(jsonPath("$[2].status").value("not_booked"))
                .andExpect(jsonPath("$[3].status").value("planned"));

        clock.setToday(parse("2026-08-10"));
        put("/api/system/capture", """
                {"enabled": true}""").andExpect(status().isOk());
        assertThat(bookingDates()).containsExactly(parse("2026-08-10"));
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private long rent(String anchor) throws Exception {
        return id(post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Miete", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "%s", "amount": 80000}""".formatted(giro, wohnen, anchor))
                .andExpect(status().isCreated()));
    }

    private List<LocalDate> bookingDates() {
        return dsl.select(BOOKING.BOOKING_DATE)
                .from(BOOKING)
                .orderBy(BOOKING.BOOKING_DATE)
                .fetch(BOOKING.BOOKING_DATE);
    }
}
