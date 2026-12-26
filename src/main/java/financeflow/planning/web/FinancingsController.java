package financeflow.planning.web;

import financeflow.ledger.AccountService;
import financeflow.ledger.CategoryService;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.planning.FinancingService;
import financeflow.planning.PlanningClock;
import financeflow.planning.domain.BalanceCheck;
import financeflow.planning.domain.Financing;
import financeflow.planning.domain.FinancingSchedule;
import financeflow.planning.domain.NewFinancing;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.PaymentKind;
import financeflow.planning.domain.RepaymentComparison;
import financeflow.shared.Money;
import generated.financeflow.api.FinancingsApi;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.CategoryRef;
import generated.financeflow.api.model.FinancingBalanceCheckInput;
import generated.financeflow.api.model.FinancingCreate;
import generated.financeflow.api.model.FinancingExtraPaymentInput;
import generated.financeflow.api.model.FinancingPayment;
import generated.financeflow.api.model.FinancingPaymentKind;
import generated.financeflow.api.model.FinancingPreview;
import generated.financeflow.api.model.FinancingSummary;
import generated.financeflow.api.model.FinancingUpdate;
import generated.financeflow.api.model.RepaymentComparisonInput;
import generated.financeflow.api.model.RepaymentDetails;
import generated.financeflow.api.model.RepaymentVariant;
import generated.financeflow.api.model.RepaymentVariantKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Financings (WP-42, ADR-0010): CRUD, terms, extra payments, balance checks, skip/undo, schedule, preview. */
@RestController
@RequestMapping("/api")
class FinancingsController implements FinancingsApi {

    private final FinancingService financings;
    private final AccountService accounts;
    private final CategoryService categories;
    private final PlanningClock clock;

    FinancingsController(
            FinancingService financings, AccountService accounts, CategoryService categories, PlanningClock clock) {
        this.financings = financings;
        this.accounts = accounts;
        this.categories = categories;
        this.clock = clock;
    }

    @Override
    public List<FinancingSummary> listFinancings() {
        Names names = names();
        LocalDate today = clock.today();
        return financings.list().stream().map(p -> summary(p, names, today)).toList();
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.Financing createFinancing(UUID key, FinancingCreate body) {
        return detail(financings.create(toDomain(body), key));
    }

    @Override
    public FinancingPreview previewFinancing(FinancingCreate body) {
        FinancingSchedule schedule = financings.preview(toDomain(body));
        LocalDate today = clock.today();
        FinancingPreview preview = new FinancingPreview(
                schedule.rows().size(),
                body.getInstallment(),
                payment(schedule.rows().getLast()),
                schedule.totalInterest().cents(),
                schedule.payoffDate(),
                schedule.hasAssumption());
        if (body.getRemainingToday() != null || body.getFirstDueDate().isBefore(today)) {
            preview.setRemainingToday(schedule.remainingOn(today).cents());
        }
        return preview;
    }

    @Override
    public generated.financeflow.api.model.Financing getFinancing(Long financingId) {
        return detail(financingId);
    }

    @Override
    public generated.financeflow.api.model.Financing updateFinancing(Long financingId, FinancingUpdate body) {
        financings.updateDetails(financingId, body.getName(), body.getNote());
        return detail(financingId);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFinancing(Long financingId) {
        financings.delete(financingId);
    }

    @Override
    public List<FinancingPayment> getFinancingSchedule(Long financingId) {
        return financings.get(financingId).schedule().rows().stream()
                .map(FinancingsController::payment)
                .toList();
    }

    @Override
    public generated.financeflow.api.model.Financing addFinancingTerms(
            Long financingId, generated.financeflow.api.model.FinancingTerms body) {
        financings.addTerms(
                financingId,
                new financeflow.planning.domain.FinancingTerms(
                        body.getValidFrom(),
                        body.getInterestRate(),
                        Money.ofCents(body.getInstallment()),
                        Boolean.TRUE.equals(body.getAssumed())));
        return detail(financingId);
    }

    @Override
    public generated.financeflow.api.model.Financing deleteFinancingTerms(Long financingId, LocalDate validFrom) {
        financings.deleteTerms(financingId, validFrom);
        return detail(financingId);
    }

    @Override
    public generated.financeflow.api.model.Financing addFinancingExtraPayment(
            Long financingId, FinancingExtraPaymentInput body) {
        financings.addExtraPayment(
                financingId,
                new financeflow.planning.domain.FinancingExtraPayment(
                        body.getDueDate(), Money.ofCents(body.getAmount())));
        return detail(financingId);
    }

    @Override
    public generated.financeflow.api.model.RepaymentComparison compareFinancingRepayment(
            Long financingId, RepaymentComparisonInput body) {
        RepaymentComparison result = financings.compareRepayment(
                financingId,
                new RepaymentComparison.Input(
                        Money.ofCents(body.getAmount()),
                        body.getDate(),
                        Money.ofCents(body.getSaleTax()),
                        body.getFeePermille(),
                        body.getReturnPermille(),
                        body.getSavingsPermille(),
                        body.getGainsTaxPermille()));
        RepaymentComparison.Repayment r = result.repayment();
        return new generated.financeflow.api.model.RepaymentComparison(
                        result.horizon(),
                        result.variants().stream()
                                .map(v -> new RepaymentVariant(
                                        apiKind(v.kind()),
                                        v.endValue().cents(),
                                        v.differenceToKeep().cents(),
                                        v.available().cents()))
                                .toList(),
                        apiKind(result.best()),
                        new RepaymentDetails(
                                r.amount().cents(),
                                r.fee().cents(),
                                r.leftover().cents(),
                                r.interestSaved().cents(),
                                r.lastPaymentBefore().cents(),
                                r.lastPaymentAfter().cents(),
                                r.payoffDate()))
                .breakEvenPermille(result.breakEvenPermille());
    }

    private static RepaymentVariantKind apiKind(RepaymentComparison.Kind kind) {
        return RepaymentVariantKind.fromValue(kind.name().toLowerCase(Locale.ROOT));
    }

    @Override
    public generated.financeflow.api.model.Financing deleteFinancingExtraPayment(Long financingId, LocalDate dueDate) {
        financings.deleteExtraPayment(financingId, dueDate);
        return detail(financingId);
    }

    @Override
    public generated.financeflow.api.model.Financing addFinancingBalanceCheck(
            Long financingId, FinancingBalanceCheckInput body) {
        financings.addBalanceCheck(financingId, new BalanceCheck(body.getDate(), Money.ofCents(body.getRemaining())));
        return detail(financingId);
    }

    @Override
    public FinancingPayment skipFinancingPayment(Long financingId, LocalDate dueDate, FinancingPaymentKind kind) {
        return payment(financings.skip(financingId, dueDate, kind(kind)));
    }

    @Override
    public FinancingPayment undoSkipFinancingPayment(Long financingId, LocalDate dueDate, FinancingPaymentKind kind) {
        return payment(financings.undoSkip(financingId, dueDate, kind(kind)));
    }

    // --- mapping -----------------------------------------------------------------------------------------------------

    private static NewFinancing toDomain(FinancingCreate body) {
        return new NewFinancing(
                body.getName(),
                body.getAccountId(),
                body.getCategoryId(),
                Money.ofCents(body.getPrincipal()),
                body.getInterestRate(),
                Money.ofCents(body.getInstallment()),
                body.getFirstDueDate(),
                body.getLastDueDate(),
                body.getFixedRateEnd(),
                body.getFollowUpRate(),
                body.getRemainingToday() == null ? null : Money.ofCents(body.getRemainingToday()),
                body.getNote());
    }

    private static PaymentKind kind(FinancingPaymentKind kind) {
        return PaymentKind.valueOf(kind.getValue().toUpperCase(Locale.ROOT));
    }

    private generated.financeflow.api.model.Financing detail(long id) {
        FinancingService.Planned planned = financings.get(id);
        Financing f = planned.financing();
        FinancingSchedule schedule = planned.schedule();
        Names names = names();
        LocalDate today = clock.today();
        Figures figures = Figures.of(planned, today);

        var result = new generated.financeflow.api.model.Financing(
                        f.id(),
                        f.name(),
                        names.account(f.accountId()),
                        f.principal().cents(),
                        rate(figures.terms().interestRate()),
                        figures.terms().installment().cents(),
                        schedule.remainingOn(today).cents(),
                        schedule.isPaidOffOn(today),
                        schedule.payoffDate(),
                        schedule.totalInterest().cents(),
                        schedule.installmentsAfter(today),
                        schedule.hasAssumption(),
                        f.firstDueDate(),
                        f.bookFrom(),
                        f.terms().stream()
                                .map(t -> new generated.financeflow.api.model.FinancingTerms(
                                        t.validFrom(),
                                        rate(t.interestRate()),
                                        t.installment().cents(),
                                        t.assumed()))
                                .toList(),
                        f.extraPayments().stream()
                                .map(e -> new generated.financeflow.api.model.FinancingExtraPayment(
                                        e.dueDate(), e.amount().cents(), extraStatus(planned, e.dueDate())))
                                .toList(),
                        f.balanceChecks().stream()
                                .map(c -> new generated.financeflow.api.model.FinancingBalanceCheck(
                                        c.date(),
                                        c.remaining().cents(),
                                        schedule.computedAtChecks()
                                                .getOrDefault(c.date(), c.remaining())
                                                .cents()))
                                .toList())
                .category(names.category(f.categoryId()))
                .lastDueDate(f.lastDueDate())
                .note(f.note())
                .bookingError(f.bookingError())
                .hasExtraPayments(!f.extraPayments().isEmpty());
        schedule.balloon().ifPresent(b -> result.setBalloon(payment(b)));
        schedule.nextAfter(today).ifPresent(n -> result.setNextPayment(payment(n)));
        figures.fixedRateEnd().ifPresent(end -> {
            result.setFixedRateEnd(end);
            result.setRemainingAtFixedRateEnd(schedule.remainingOn(end).cents());
        });
        f.firstAssumed().ifPresent(t -> result.setAssumedRate(rate(t.interestRate())));
        return result;
    }

    private static FinancingSummary summary(FinancingService.Planned planned, Names names, LocalDate today) {
        Financing f = planned.financing();
        FinancingSchedule schedule = planned.schedule();
        Figures figures = Figures.of(planned, today);
        FinancingSummary result = new FinancingSummary(
                        f.id(),
                        f.name(),
                        names.account(f.accountId()),
                        f.principal().cents(),
                        rate(figures.terms().interestRate()),
                        figures.terms().installment().cents(),
                        schedule.remainingOn(today).cents(),
                        schedule.isPaidOffOn(today),
                        f.firstDueDate(),
                        schedule.payoffDate(),
                        schedule.totalInterest().cents(),
                        schedule.installmentsAfter(today),
                        schedule.hasAssumption())
                .category(names.category(f.categoryId()))
                .bookingError(f.bookingError())
                .hasExtraPayments(!f.extraPayments().isEmpty());
        schedule.balloon().ifPresent(b -> result.setBalloon(payment(b)));
        figures.fixedRateEnd().ifPresent(result::setFixedRateEnd);
        f.firstAssumed().ifPresent(t -> result.setAssumedRate(rate(t.interestRate())));
        return result;
    }

    /**
     * Figures shared by list and detail.
     *
     * @param terms the terms valid today (before the start: the first ones)
     * @param fixedRateEnd the last payment before the first assumed terms version
     */
    private record Figures(financeflow.planning.domain.FinancingTerms terms, Optional<LocalDate> fixedRateEnd) {

        static Figures of(FinancingService.Planned planned, LocalDate today) {
            Financing f = planned.financing();
            Optional<LocalDate> end = f.firstAssumed()
                    .map(assumed -> planned.schedule().rows().stream()
                            .filter(r -> r.kind() == PaymentKind.INSTALLMENT)
                            .map(FinancingSchedule.Row::dueDate)
                            .filter(d -> d.isBefore(assumed.validFrom()))
                            .reduce((a, b) -> b)
                            .orElse(assumed.validFrom().minusDays(1)));
            return new Figures(f.termsOn(today), end);
        }
    }

    /** The extra payment's status from the schedule; one after the payoff date stays "planned" (it never applies). */
    private static generated.financeflow.api.model.OccurrenceStatus extraStatus(
            FinancingService.Planned planned, LocalDate dueDate) {
        return status(planned.schedule().rows().stream()
                .filter(r -> r.kind() == PaymentKind.EXTRA && r.dueDate().equals(dueDate))
                .map(FinancingSchedule.Row::status)
                .findFirst()
                .orElse(OccurrenceStatus.PLANNED));
    }

    static FinancingPayment payment(FinancingSchedule.Row r) {
        return new FinancingPayment(
                        r.dueDate(),
                        apiKind(r.kind()),
                        r.payment().cents(),
                        r.interest().cents(),
                        r.principal().cents(),
                        r.remaining().cents(),
                        status(r.status()),
                        r.assumed(),
                        r.last(),
                        r.balloon())
                .bookingId(r.bookingId());
    }

    static FinancingPaymentKind apiKind(PaymentKind kind) {
        return FinancingPaymentKind.fromValue(kind.name().toLowerCase(Locale.ROOT));
    }

    private static generated.financeflow.api.model.OccurrenceStatus status(OccurrenceStatus status) {
        return generated.financeflow.api.model.OccurrenceStatus.fromValue(
                status.name().toLowerCase(Locale.ROOT));
    }

    /** Without trailing zeros: 3.600 → 3.6, 0.000 → 0. */
    private static BigDecimal rate(BigDecimal rate) {
        BigDecimal stripped = rate.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    /** Account and category names for the response; a handful of rows, read once per request. */
    private Names names() {
        return new Names(
                accounts.list().stream().collect(Collectors.toMap(AccountDetails::id, Function.identity())),
                categories.list().stream().collect(Collectors.toMap(CategoryDetails::id, Function.identity())));
    }

    private record Names(Map<Long, AccountDetails> accounts, Map<Long, CategoryDetails> categories) {

        AccountRef account(long id) {
            AccountDetails a = accounts.get(id);
            return new AccountRef(id, a == null ? "?" : a.name());
        }

        CategoryRef category(long id) {
            CategoryDetails c = categories.get(id);
            if (c == null) {
                return new CategoryRef(id, "?");
            }
            if (c.isMain()) {
                return new CategoryRef(id, c.name());
            }
            CategoryDetails main = categories.get(c.parentId());
            return new CategoryRef(id, main == null ? "?" : main.name()).subcategory(c.name());
        }
    }
}
