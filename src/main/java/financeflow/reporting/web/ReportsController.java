package financeflow.reporting.web;

import financeflow.reporting.Amounts;
import financeflow.reporting.BookingLine;
import financeflow.reporting.Cell;
import financeflow.reporting.CostType;
import financeflow.reporting.IncomeExpenseReport;
import financeflow.reporting.ReportKind;
import financeflow.reporting.Scope;
import financeflow.reporting.YearReport;
import financeflow.shared.Money;
import generated.financeflow.api.ReportsApi;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.Booking;
import generated.financeflow.api.model.BookingKind;
import generated.financeflow.api.model.CategoryRef;
import generated.financeflow.api.model.ReportGroup;
import generated.financeflow.api.model.ReportMainCategory;
import generated.financeflow.api.model.ReportPlanned;
import generated.financeflow.api.model.ReportPlannedItem;
import generated.financeflow.api.model.ReportRow;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Income and expenses views (WP-26, FR-IE-*): CQRS-lite, the report's view model mapped onto the contract. */
@RestController
@RequestMapping("/api")
class ReportsController implements ReportsApi {

    private final IncomeExpenseReport report;

    ReportsController(IncomeExpenseReport report) {
        this.report = report;
    }

    @Override
    public List<Integer> listReportYears(generated.financeflow.api.model.Scope scope) {
        return report.years(scope(scope));
    }

    @Override
    public generated.financeflow.api.model.YearReport getYearReport(
            generated.financeflow.api.model.ReportKind kind,
            Integer year,
            generated.financeflow.api.model.Scope scope,
            Boolean includePlanned) {
        YearReport y = report.year(kind(kind), scope(scope), year, !Boolean.FALSE.equals(includePlanned));
        return new generated.financeflow.api.model.YearReport(
                        y.year(),
                        kind,
                        scope,
                        y.groups().stream().map(ReportsController::group).toList(),
                        amounts(y.total()))
                .planned(y.planned() == null ? null : planned(y.planned()));
    }

    /** At most one of cost type, main category and category picks the row; none means the total row. */
    @Override
    public List<Booking> getReportCellBookings(
            generated.financeflow.api.model.ReportKind kind,
            Integer year,
            generated.financeflow.api.model.Scope scope,
            Integer month,
            generated.financeflow.api.model.CostType costType,
            Long mainCategoryId,
            Long categoryId,
            LocalDate until) {
        if (Stream.of(costType, mainCategoryId, categoryId)
                        .filter(x -> x != null)
                        .count()
                > 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "at most one of costType, mainCategoryId, categoryId");
        }
        if (costType != null && kind == generated.financeflow.api.model.ReportKind.INCOME) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "income has no cost types");
        }
        Cell cell = new Cell(
                kind(kind),
                scope(scope),
                year,
                month,
                costType == null ? null : CostType.valueOf(costType.name()),
                mainCategoryId,
                categoryId,
                until);
        BookingKind bookingKind = BookingKind.fromValue(kind.getValue());
        return report.cell(cell).stream()
                .map(line -> booking(line, bookingKind))
                .toList();
    }

    private static ReportGroup group(YearReport.Group g) {
        return new ReportGroup(g.mains().stream().map(ReportsController::main).toList(), amounts(g.subtotal()))
                .costType(
                        g.costType() == null
                                ? null
                                : generated.financeflow.api.model.CostType.fromValue(
                                        g.costType().name().toLowerCase(Locale.ROOT)));
    }

    private static ReportMainCategory main(YearReport.MainCategory m) {
        return new ReportMainCategory(
                m.id(),
                m.name(),
                m.archived(),
                m.rows().stream().map(ReportsController::row).toList(),
                amounts(m.subtotal()));
    }

    private static ReportRow row(YearReport.Row r) {
        return new ReportRow(r.categoryId(), r.archived(), amounts(r.amounts()))
                .name(r.name())
                .planned(r.planned() ? Boolean.TRUE : null);
    }

    private static ReportPlanned planned(YearReport.Planned p) {
        return new ReportPlanned(
                        p.categoryId(),
                        p.mainCategoryId(),
                        p.month(),
                        p.amount().cents(),
                        p.items().stream()
                                .map(i -> new ReportPlannedItem(
                                        i.id(), i.name(), i.countedPrice().cents()))
                                .toList())
                .costType(
                        p.costType() == null
                                ? null
                                : generated.financeflow.api.model.CostType.fromValue(
                                        p.costType().name().toLowerCase(Locale.ROOT)));
    }

    private static generated.financeflow.api.model.Amounts amounts(Amounts a) {
        return new generated.financeflow.api.model.Amounts(
                a.months().stream().map(Money::cents).toList(), a.year().cents());
    }

    private static Booking booking(BookingLine l, BookingKind kind) {
        return new Booking(l.id(), kind, l.date(), l.amount().cents(), new AccountRef(l.accountId(), l.account()))
                .category(new CategoryRef(l.categoryId(), l.mainCategory()).subcategory(l.subcategory()))
                .note(l.note())
                .description(l.description());
    }

    private static ReportKind kind(generated.financeflow.api.model.ReportKind kind) {
        return ReportKind.valueOf(kind.name());
    }

    private static Scope scope(generated.financeflow.api.model.Scope scope) {
        return Scope.valueOf(scope.name());
    }
}
