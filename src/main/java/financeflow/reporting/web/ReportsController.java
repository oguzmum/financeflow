package financeflow.reporting.web;

import financeflow.reporting.Amounts;
import financeflow.reporting.BookingLine;
import financeflow.reporting.Cell;
import financeflow.reporting.CostType;
import financeflow.reporting.IncomeExpenseReport;
import financeflow.reporting.InvalidStatisticsRequest;
import financeflow.reporting.Period;
import financeflow.reporting.PeriodCell;
import financeflow.reporting.PeriodReport;
import financeflow.reporting.ReportKind;
import financeflow.reporting.Scope;
import financeflow.reporting.YearReport;
import financeflow.shared.Money;
import generated.financeflow.api.ReportsApi;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.Booking;
import generated.financeflow.api.model.BookingKind;
import generated.financeflow.api.model.CategoryRef;
import generated.financeflow.api.model.PeriodGroup;
import generated.financeflow.api.model.PeriodMainCategory;
import generated.financeflow.api.model.PeriodRow;
import generated.financeflow.api.model.ReportGroup;
import generated.financeflow.api.model.ReportMainCategory;
import generated.financeflow.api.model.ReportPlanned;
import generated.financeflow.api.model.ReportPlannedItem;
import generated.financeflow.api.model.ReportRow;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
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
        checkRow(kind, costType, mainCategoryId, categoryId);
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

    @Override
    public generated.financeflow.api.model.PeriodReport getPeriodReport(
            generated.financeflow.api.model.ReportKind reportKind,
            generated.financeflow.api.model.Scope scope,
            Integer from,
            Integer to) {
        PeriodReport p = answer(() -> report.period(kind(reportKind), scope(scope), new Period(from, to)));
        return new generated.financeflow.api.model.PeriodReport(
                p.period().from(),
                p.period().to(),
                reportKind,
                scope,
                p.cutoff(),
                p.years(),
                p.groups().stream().map(ReportsController::periodGroup).toList(),
                yearAmounts(p.total()));
    }

    @Override
    public List<Booking> getPeriodCellBookings(
            generated.financeflow.api.model.ReportKind reportKind,
            generated.financeflow.api.model.Scope scope,
            Integer from,
            Integer to,
            Integer year,
            generated.financeflow.api.model.CostType costType,
            Long mainCategoryId,
            Long categoryId) {
        checkRow(reportKind, costType, mainCategoryId, categoryId);
        BookingKind bookingKind = BookingKind.fromValue(reportKind.getValue());
        return answer(() -> report.periodCell(new PeriodCell(
                        kind(reportKind),
                        scope(scope),
                        new Period(from, to),
                        year,
                        costType == null ? null : CostType.valueOf(costType.name()),
                        mainCategoryId,
                        categoryId)))
                .stream()
                .map(line -> booking(line, bookingKind))
                .toList();
    }

    private static void checkRow(
            generated.financeflow.api.model.ReportKind kind,
            generated.financeflow.api.model.CostType costType,
            Long mainCategoryId,
            Long categoryId) {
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
    }

    private static <T> T answer(Supplier<T> query) {
        try {
            return query.get();
        } catch (InvalidStatisticsRequest e) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
            problem.setProperty("code", "VALIDATION");
            throw new ErrorResponseException(HttpStatus.BAD_REQUEST, problem, e);
        }
    }

    private static PeriodGroup periodGroup(PeriodReport.Group g) {
        return new PeriodGroup(
                        g.mains().stream()
                                .map(m -> new PeriodMainCategory(
                                        m.id(),
                                        m.name(),
                                        m.archived(),
                                        m.rows().stream()
                                                .map(r -> new PeriodRow(
                                                                r.categoryId(), r.archived(), yearAmounts(r.amounts()))
                                                        .name(r.name()))
                                                .toList(),
                                        yearAmounts(m.subtotal())))
                                .toList(),
                        yearAmounts(g.subtotal()))
                .costType(
                        g.costType() == null
                                ? null
                                : generated.financeflow.api.model.CostType.fromValue(
                                        g.costType().name().toLowerCase(Locale.ROOT)));
    }

    private static generated.financeflow.api.model.YearAmounts yearAmounts(PeriodReport.YearAmounts a) {
        return new generated.financeflow.api.model.YearAmounts(
                a.years().stream().map(Money::cents).toList(), a.sum().cents());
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
