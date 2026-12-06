package financeflow.reporting.web;

import financeflow.reporting.CostType;
import financeflow.reporting.InvalidStatisticsRequest;
import financeflow.reporting.Period;
import financeflow.reporting.PeriodStatistics;
import financeflow.reporting.ReportKind;
import financeflow.reporting.SavingsRateYear;
import financeflow.reporting.Scope;
import financeflow.reporting.StatisticsReport;
import financeflow.reporting.TrendRange;
import financeflow.reporting.TrendStatistics;
import financeflow.reporting.YearStatistics;
import financeflow.shared.Money;
import generated.financeflow.api.StatisticsApi;
import generated.financeflow.api.model.ComparisonCostType;
import generated.financeflow.api.model.ComparisonMain;
import generated.financeflow.api.model.ComparisonRow;
import generated.financeflow.api.model.ComparisonValues;
import generated.financeflow.api.model.CostTypeShare;
import generated.financeflow.api.model.KeyFigure;
import generated.financeflow.api.model.KeyFigures;
import generated.financeflow.api.model.MainShare;
import generated.financeflow.api.model.MonthlyComparison;
import generated.financeflow.api.model.PeriodFigure;
import generated.financeflow.api.model.Shares;
import generated.financeflow.api.model.TrendMonth;
import generated.financeflow.api.model.TrendSummary;
import generated.financeflow.api.model.TrendYear;
import generated.financeflow.api.model.YearComparison;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dynamic statistics (WP-44, FR-IE-6): the view models of {@link StatisticsReport} mapped onto the contract. */
@RestController
@RequestMapping("/api")
class StatisticsController implements StatisticsApi {

    private final StatisticsReport statistics;

    StatisticsController(StatisticsReport statistics) {
        this.statistics = statistics;
    }

    @Override
    public generated.financeflow.api.model.YearStatistics getYearStatistics(
            generated.financeflow.api.model.ReportKind kind,
            generated.financeflow.api.model.Scope scope,
            Integer year) {
        YearStatistics y = answer(() -> statistics.year(kind(kind), scope(scope), year));
        YearStatistics.KeyFigures k = y.keyFigures();
        KeyFigures keyFigures = new KeyFigures(
                        k.months(),
                        k.previousMonths(),
                        figure(k.income()),
                        figure(k.expense()),
                        figure(k.fixed()),
                        figure(k.variable()))
                .savingsRate(number(k.savingsRate()))
                .previousSavingsRate(number(k.previousSavingsRate()))
                .savingsRateChange(number(k.savingsRateChange()));
        YearStatistics.Comparison c = y.comparison();
        YearComparison comparison = new YearComparison(
                c.mains().stream().map(StatisticsController::main).toList(),
                c.costTypes().stream()
                        .map(t -> new ComparisonCostType(costType(t.costType()), values(t.values())))
                        .toList(),
                values(c.total()));
        Shares shares = shares(y.shares());
        return new generated.financeflow.api.model.YearStatistics(
                y.year(),
                kind,
                scope,
                y.current(),
                y.cutoff(),
                y.hasPrevious(),
                keyFigures,
                comparison,
                new MonthlyComparison(
                        cents(y.monthly().current()), cents(y.monthly().previous())),
                shares);
    }

    @Override
    public generated.financeflow.api.model.TrendStatistics getTrendStatistics(
            generated.financeflow.api.model.ReportKind kind,
            generated.financeflow.api.model.Scope scope,
            String category,
            generated.financeflow.api.model.TrendRange range) {
        Long categoryId = categoryId(category);
        TrendStatistics t = answer(() -> statistics.trend(kind(kind), scope(scope), categoryId, range(range)));
        TrendStatistics.Summary s = t.summary();
        return new generated.financeflow.api.model.TrendStatistics(
                        kind,
                        scope,
                        range,
                        t.cutoff(),
                        t.months().stream().map(StatisticsController::month).toList(),
                        new TrendSummary(s.fullMonths())
                                .average(
                                        s.average() == null ? null : s.average().cents())
                                .highest(s.highest() == null ? null : month(s.highest()))
                                .lowest(s.lowest() == null ? null : month(s.lowest())),
                        t.years().stream()
                                .map(y -> new TrendYear(y.year(), y.sum().cents(), y.current()))
                                .toList())
                .categoryId(t.categoryId());
    }

    @Override
    public generated.financeflow.api.model.PeriodStatistics getPeriodStatistics(
            generated.financeflow.api.model.Scope scope, Integer from, Integer to) {
        PeriodStatistics p = answer(() -> statistics.period(scope(scope), new Period(from, to)));
        return new generated.financeflow.api.model.PeriodStatistics(
                        p.period().from(),
                        p.period().to(),
                        scope,
                        p.cutoff(),
                        p.current(),
                        p.months(),
                        figure(p.income()),
                        figure(p.expense()),
                        figure(p.fixed()),
                        figure(p.variable()),
                        p.years().stream()
                                .map(StatisticsController::savingsRate)
                                .toList(),
                        shares(p.expenseShares()),
                        shares(p.incomeShares()))
                .savingsRate(number(p.savingsRate()));
    }

    private static PeriodFigure figure(PeriodStatistics.Figure f) {
        return new PeriodFigure(f.sum().cents()).average(cents(f.average())).yearAverage(cents(f.yearAverage()));
    }

    private static Shares shares(YearStatistics.Shares s) {
        return new Shares(
                s.total().cents(),
                s.mains().stream()
                        .map(m -> new MainShare(m.id(), m.name(), m.amount().cents(), number(m.percent()))
                                .costType(costType(m.costType())))
                        .toList(),
                s.costTypes().stream()
                        .map(t -> new CostTypeShare(
                                costType(t.costType()), t.amount().cents(), number(t.percent())))
                        .toList());
    }

    @Override
    public List<generated.financeflow.api.model.SavingsRateYear> getSavingsRates(
            generated.financeflow.api.model.Scope scope) {
        return statistics.savingsRates(scope(scope)).stream()
                .map(StatisticsController::savingsRate)
                .toList();
    }

    private static generated.financeflow.api.model.SavingsRateYear savingsRate(SavingsRateYear y) {
        return new generated.financeflow.api.model.SavingsRateYear(
                        y.year(),
                        y.income().cents(),
                        y.expense().cents(),
                        y.result().cents(),
                        y.current())
                .rate(number(y.rate()));
    }

    private static ComparisonMain main(YearStatistics.ComparisonMain m) {
        return new ComparisonMain(
                        m.id(),
                        m.name(),
                        m.archived(),
                        values(m.values()),
                        m.rows().stream()
                                .map(r -> new ComparisonRow(r.categoryId(), r.archived(), values(r.values()))
                                        .name(r.name()))
                                .toList())
                .costType(costType(m.costType()));
    }

    private static ComparisonValues values(YearStatistics.Change change) {
        return new ComparisonValues(
                        change.current().cents(),
                        change.previous().cents(),
                        change.change().cents())
                .changePercent(number(change.changePercent()));
    }

    private static KeyFigure figure(YearStatistics.KeyFigure f) {
        return new KeyFigure(f.sum().cents(), f.previousSum().cents())
                .average(cents(f.average()))
                .previousAverage(cents(f.previousAverage()))
                .averageChange(cents(f.averageChange()));
    }

    private static TrendMonth month(TrendStatistics.Month m) {
        return new TrendMonth(m.year(), m.month(), m.sum().cents(), m.current())
                .movingAverage(cents(m.movingAverage()));
    }

    /** {@code all} or a category ID; anything else is a 400. */
    private static Long categoryId(String category) {
        if ("all".equals(category)) {
            return null;
        }
        try {
            return Long.valueOf(category);
        } catch (NumberFormatException e) {
            throw badRequest("Kategorie muss eine ID oder „all“ sein.", e);
        }
    }

    private static <T> T answer(Supplier<T> query) {
        try {
            return query.get();
        } catch (InvalidStatisticsRequest e) {
            throw badRequest(e.getMessage(), e);
        }
    }

    private static ErrorResponseException badRequest(String detail, Throwable cause) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setProperty("code", "VALIDATION");
        return new ErrorResponseException(HttpStatus.BAD_REQUEST, problem, cause);
    }

    private static Double number(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }

    private static Long cents(Money money) {
        return money == null ? null : money.cents();
    }

    private static List<Long> cents(List<Money> values) {
        return values.stream().map(Money::cents).toList();
    }

    private static generated.financeflow.api.model.CostType costType(CostType costType) {
        return costType == null
                ? null
                : generated.financeflow.api.model.CostType.fromValue(
                        costType.name().toLowerCase(Locale.ROOT));
    }

    private static TrendRange range(generated.financeflow.api.model.TrendRange range) {
        return switch (range) {
            case _12M -> TrendRange.LAST_12_MONTHS;
            case _5Y -> TrendRange.LAST_5_YEARS;
            case ALL -> TrendRange.ALL;
        };
    }

    private static ReportKind kind(generated.financeflow.api.model.ReportKind kind) {
        return ReportKind.valueOf(kind.name());
    }

    private static Scope scope(generated.financeflow.api.model.Scope scope) {
        return Scope.valueOf(scope.name());
    }
}
