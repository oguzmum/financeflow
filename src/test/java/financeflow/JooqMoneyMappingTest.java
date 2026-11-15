package financeflow;

import static financeflow.ledger.schema.Tables.BOOKING;
import static org.assertj.core.api.Assertions.assertThat;

import financeflow.shared.Money;
import org.junit.jupiter.api.Test;

/** The jOOQ codegen maps amount columns to {@link Money} (ADR-0006), so no raw long cents leak into the code. */
class JooqMoneyMappingTest {

    @Test
    void bookingAmountIsMoney() {
        assertThat(BOOKING.AMOUNT.getType()).isEqualTo(Money.class);
        assertThat(BOOKING.AMOUNT.getConverter().fromType()).isEqualTo(Long.class);
    }
}
