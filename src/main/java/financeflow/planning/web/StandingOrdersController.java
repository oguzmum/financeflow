package financeflow.planning.web;

import financeflow.ledger.AccountService;
import financeflow.ledger.CategoryService;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.planning.FinancingService;
import financeflow.planning.PlanningClock;
import financeflow.planning.StandingOrderService;
import financeflow.planning.domain.AmountVersion;
import financeflow.planning.domain.Interval;
import financeflow.planning.domain.MonthlyOverview;
import financeflow.planning.domain.NewStandingOrder;
import financeflow.planning.domain.Occurrence;
import financeflow.planning.domain.PaymentKind;
import financeflow.planning.domain.StandingOrder;
import financeflow.planning.domain.StandingOrderKind;
import financeflow.shared.Money;
import generated.financeflow.api.StandingOrdersApi;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.BookingOrigin;
import generated.financeflow.api.model.CategoryRef;
import generated.financeflow.api.model.OccurrenceStatus;
import generated.financeflow.api.model.OverviewItem;
import generated.financeflow.api.model.OverviewSection;
import generated.financeflow.api.model.PaidFromItem;
import generated.financeflow.api.model.PlannedAmountChange;
import generated.financeflow.api.model.StandingOrderCreate;
import generated.financeflow.api.model.StandingOrderEnd;
import generated.financeflow.api.model.StandingOrderError;
import generated.financeflow.api.model.StandingOrderInterval;
import generated.financeflow.api.model.StandingOrderOverview;
import generated.financeflow.api.model.StandingOrderSummary;
import generated.financeflow.api.model.StandingOrderUpdate;
import generated.financeflow.api.model.TransferRecommendation;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Standing orders (WP-39, ADR-0009): CRUD, amount versions, skip/undo, monthly overview, origin lookup. */
@RestController
@RequestMapping("/api")
class StandingOrdersController implements StandingOrdersApi {

    /** Detail page: the next 3 and the last 6 occurrences (WP-40). */
    private static final int UPCOMING = 3;

    private static final int RECENT = 6;

    private final StandingOrderService orders;
    private final FinancingService financings;
    private final AccountService accounts;
    private final CategoryService categories;
    private final PlanningClock clock;

    StandingOrdersController(
            StandingOrderService orders,
            FinancingService financings,
            AccountService accounts,
            CategoryService categories,
            PlanningClock clock) {
        this.orders = orders;
        this.financings = financings;
        this.accounts = accounts;
        this.categories = categories;
        this.clock = clock;
    }

    @Override
    public List<StandingOrderSummary> listStandingOrders(Long accountId) {
        Names names = names();
        if (accountId != null) {
            accounts.get(accountId); // 404 for an unknown account
        }
        LocalDate today = clock.today();
        return orders.list(accountId).stream()
                .map(o -> summary(o, names, today))
                .toList();
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.StandingOrder createStandingOrder(UUID key, StandingOrderCreate body) {
        long id = orders.create(
                new NewStandingOrder(
                        body.getName(),
                        toDomain(body.getKind(), StandingOrderKind.class),
                        body.getAccountId(),
                        body.getToAccountId(),
                        body.getCategoryId(),
                        toDomain(body.getInterval(), Interval.class),
                        body.getAnchorDate(),
                        body.getEndDate(),
                        Money.ofCents(body.getAmount()),
                        body.getNote()),
                key);
        return detail(id);
    }

    @Override
    public generated.financeflow.api.model.StandingOrder getStandingOrder(Long standingOrderId) {
        return detail(standingOrderId);
    }

    @Override
    public generated.financeflow.api.model.StandingOrder updateStandingOrder(
            Long standingOrderId, StandingOrderUpdate body) {
        orders.updateDetails(
                standingOrderId,
                body.getName(),
                body.getEndDate(),
                body.getNote(),
                body.getAmount() == null ? null : Money.ofCents(body.getAmount()));
        return detail(standingOrderId);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteStandingOrder(Long standingOrderId) {
        orders.delete(standingOrderId);
    }

    @Override
    public generated.financeflow.api.model.StandingOrder endStandingOrder(Long standingOrderId, StandingOrderEnd body) {
        LocalDate endDate = body == null || body.getEndDate() == null ? clock.today() : body.getEndDate();
        orders.end(standingOrderId, endDate);
        return detail(standingOrderId);
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.StandingOrder addStandingOrderAmount(
            UUID key, Long standingOrderId, generated.financeflow.api.model.AmountVersion body) {
        orders.addAmount(standingOrderId, new AmountVersion(body.getValidFrom(), Money.ofCents(body.getAmount())), key);
        return detail(standingOrderId);
    }

    @Override
    public generated.financeflow.api.model.Occurrence skipOccurrence(Long standingOrderId, LocalDate dueDate) {
        return toApi(orders.skip(standingOrderId, dueDate));
    }

    @Override
    public generated.financeflow.api.model.Occurrence undoSkipOccurrence(Long standingOrderId, LocalDate dueDate) {
        return toApi(orders.undoSkip(standingOrderId, dueDate));
    }

    @Override
    public StandingOrderOverview getStandingOrderOverview(Long accountId, Integer year, Integer month) {
        accounts.get(accountId); // 404 for an unknown account
        YearMonth current = YearMonth.from(clock.today());
        YearMonth selected =
                YearMonth.of(year == null ? current.getYear() : year, month == null ? current.getMonthValue() : month);
        List<MonthlyOverview.FinancingItem> financed =
                financings.payments(selected.atDay(1), selected.atEndOfMonth()).stream()
                        .map(p -> new MonthlyOverview.FinancingItem(p.financing(), p.row()))
                        .toList();
        MonthlyOverview overview = orders.overview(accountId, selected, financed);
        Names names = names();

        StandingOrderOverview result = new StandingOrderOverview(
                accountId,
                selected.getYear(),
                selected.getMonthValue(),
                section(overview.income(), names),
                section(overview.costs(), names),
                section(overview.transfers(), names),
                overview.left().cents(),
                overview.recommendations().stream()
                        .map(r -> recommendation(r, names))
                        .toList(),
                overview.plannedChanges().stream()
                        .map(c -> new PlannedAmountChange(
                                c.order().id(),
                                c.order().name(),
                                c.version().validFrom(),
                                c.version().amount().cents(),
                                c.previousAmount().cents()))
                        .toList(),
                overview.errors().stream()
                        .map(o -> new StandingOrderError(o.id(), o.name(), o.bookingError()))
                        .toList());
        return result;
    }

    @Override
    public List<BookingOrigin> getBookingOrigins(List<Long> bookingIds) {
        List<BookingOrigin> result = new ArrayList<>();
        orders.origins(bookingIds)
                .forEach(o -> result.add(new BookingOrigin(o.bookingId(), o.dueDate())
                        .standingOrderId(o.standingOrderId())
                        .standingOrderName(o.standingOrderName())));
        // Financing payments (WP-42): the booking list's badge reads "Finanzierung"
        financings
                .origins(bookingIds)
                .forEach(o -> result.add(new BookingOrigin(o.bookingId(), o.dueDate())
                        .financingId(o.financingId())
                        .financingName(o.name())
                        .paymentKind(FinancingsController.apiKind(o.kind()))));
        result.sort(Comparator.comparing(BookingOrigin::getBookingId));
        return result;
    }

    // --- mapping -----------------------------------------------------------------------------------------------------

    private generated.financeflow.api.model.StandingOrder detail(long id) {
        StandingOrder o = orders.get(id);
        Names names = names();
        LocalDate today = clock.today();
        var result = new generated.financeflow.api.model.StandingOrder(
                        o.id(),
                        o.name(),
                        kind(o.kind()),
                        names.account(o.accountId()),
                        interval(o.interval()),
                        o.anchorDate(),
                        o.bookFrom(),
                        o.isEndedOn(today),
                        o.amountOn(today).cents(),
                        o.amounts().stream()
                                .map(v -> new generated.financeflow.api.model.AmountVersion(
                                        v.validFrom(), v.amount().cents()))
                                .toList(),
                        orders.upcoming(id, UPCOMING).stream()
                                .map(StandingOrdersController::toApi)
                                .toList(),
                        orders.recent(id, RECENT).stream()
                                .map(StandingOrdersController::toApi)
                                .toList())
                .endDate(o.endDate())
                .note(o.note())
                .bookingError(o.bookingError());
        if (o.toAccountId() != null) {
            result.toAccount(names.account(o.toAccountId()));
        }
        if (o.categoryId() != null) {
            result.category(names.category(o.categoryId()));
        }
        return result;
    }

    private static StandingOrderSummary summary(StandingOrder o, Names names, LocalDate today) {
        StandingOrderSummary summary = new StandingOrderSummary(
                        o.id(),
                        o.name(),
                        kind(o.kind()),
                        names.account(o.accountId()),
                        interval(o.interval()),
                        o.anchorDate(),
                        o.isEndedOn(today),
                        o.amountOn(today).cents())
                .endDate(o.endDate())
                .bookingError(o.bookingError());
        if (o.toAccountId() != null) {
            summary.toAccount(names.account(o.toAccountId()));
        }
        if (o.categoryId() != null) {
            summary.category(names.category(o.categoryId()));
        }
        o.plannedChangeAfter(today)
                .ifPresent(v -> summary.nextAmountChange(new generated.financeflow.api.model.AmountVersion(
                        v.validFrom(), v.amount().cents())));
        return summary;
    }

    private static OverviewSection section(MonthlyOverview.Section section, Names names) {
        List<OverviewItem> items = new ArrayList<>(
                section.items().stream().map(i -> item(i, names)).toList());
        section.financings().forEach(f -> items.add(financingItem(f, names)));
        // By due date, then name (standing orders and financing payments mixed)
        items.sort(Comparator.comparing(OverviewItem::getDueDate)
                .thenComparing(OverviewItem::getName, String.CASE_INSENSITIVE_ORDER));
        return new OverviewSection(items, section.total().cents());
    }

    /** A financing payment under "Kosten" (WP-42): an expense, monthly, with a link to the financing. */
    private static OverviewItem financingItem(MonthlyOverview.FinancingItem f, Names names) {
        var row = f.row();
        String name = row.kind() == PaymentKind.EXTRA
                ? f.financing().name() + " · Sondertilgung"
                : f.financing().name();
        return new OverviewItem(
                        name,
                        generated.financeflow.api.model.StandingOrderKind.EXPENSE,
                        StandingOrderInterval.MONTHLY,
                        row.dueDate(),
                        row.payment().cents(),
                        OccurrenceStatus.fromValue(lower(row.status())))
                .financingId(f.financing().id())
                .paymentKind(FinancingsController.apiKind(row.kind()))
                .balloon(row.balloon())
                .bookingId(row.bookingId())
                .bookingError(f.financing().bookingError())
                .category(names.category(f.financing().categoryId()));
    }

    private static OverviewItem item(MonthlyOverview.Item i, Names names) {
        StandingOrder o = i.order();
        Occurrence occurrence = i.occurrence();
        OverviewItem item = new OverviewItem(
                        o.name(),
                        kind(o.kind()),
                        interval(o.interval()),
                        occurrence.dueDate(),
                        occurrence.amount().cents(),
                        status(occurrence))
                .standingOrderId(o.id())
                .bookingId(occurrence.bookingId())
                .bookingError(o.bookingError());
        if (o.toAccountId() != null) {
            item.toAccount(names.account(o.toAccountId()));
        }
        if (o.categoryId() != null) {
            item.category(names.category(o.categoryId()));
        }
        i.nextAmountChange()
                .ifPresent(v -> item.nextAmountChange(new generated.financeflow.api.model.AmountVersion(
                        v.validFrom(), v.amount().cents())));
        i.recommendedAmount().ifPresent(m -> item.recommendedAmount(m.cents()));
        return item;
    }

    private static TransferRecommendation recommendation(MonthlyOverview.Recommendation r, Names names) {
        return new TransferRecommendation(
                names.account(r.accountId()),
                r.recommendedMonthly().cents(),
                r.actualMonthly().cents(),
                r.yearlyTotal().cents(),
                r.paidFrom().stream()
                        .map(p -> new PaidFromItem(
                                        p.order().id(),
                                        p.order().name(),
                                        names.account(p.order().accountId()),
                                        interval(p.order().interval()),
                                        p.amount().cents(),
                                        p.yearlyAmount().cents())
                                .nextDueDate(p.nextDueDate().orElse(null)))
                        .toList());
    }

    private static generated.financeflow.api.model.Occurrence toApi(Occurrence o) {
        return new generated.financeflow.api.model.Occurrence(
                        o.dueDate(), o.amount().cents(), status(o))
                .bookingId(o.bookingId());
    }

    private static OccurrenceStatus status(Occurrence o) {
        return OccurrenceStatus.fromValue(lower(o.status()));
    }

    private static generated.financeflow.api.model.StandingOrderKind kind(StandingOrderKind kind) {
        return generated.financeflow.api.model.StandingOrderKind.fromValue(lower(kind));
    }

    private static StandingOrderInterval interval(Interval interval) {
        return StandingOrderInterval.fromValue(lower(interval));
    }

    private static <E extends Enum<E>> E toDomain(Enum<?> api, Class<E> type) {
        return api == null ? null : Enum.valueOf(type, api.name());
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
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

        /** Like a booking's category: the main category, plus the subcategory if it is one. */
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
