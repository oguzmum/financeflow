package financeflow.migration.domain;

import financeflow.ledger.domain.BookingKind;
import java.util.List;

/**
 * Everything the migration will write, without problems: the accounts and category tree from the file, every booking
 * and every ignored line. Every source data line is in exactly one booking or one ignored line (S-2.1).
 */
public record MigrationPlan(
        MigrationFile file, List<PlannedBooking> bookings, List<IgnoredLine> ignored, int dataLines) {

    public MigrationPlan {
        bookings = List.copyOf(bookings);
        ignored = List.copyOf(ignored);
    }

    public long count(BookingKind kind) {
        return bookings.stream().filter(b -> b.kind() == kind).count();
    }

    /** Source lines covered: income + expense + 2 × transfers + corrections + ignored. */
    public int coveredLines() {
        return bookings.stream().mapToInt(b -> b.sources().size()).sum() + ignored.size();
    }
}
