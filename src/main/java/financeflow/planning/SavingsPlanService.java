package financeflow.planning;

import financeflow.ledger.AccountService;
import financeflow.ledger.LedgerQueries;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountScope;
import financeflow.planning.domain.CompoundInterest;
import financeflow.planning.domain.SavingsPlan;
import financeflow.planning.domain.SavingsPlanEtf;
import financeflow.planning.domain.SavingsPlanRepository;
import financeflow.planning.domain.SavingsPlanViolation;
import financeflow.planning.domain.SavingsRate;
import financeflow.planning.domain.StandingOrderRepository;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases of the savings plan (WP-46, FR-ETF-1…3): the stored ETF list, and the split of the savings rate and the
 * compound interest, both computed on request. Defaults come from the standing orders into a depot (savings rate) and
 * the booked depot balance (start capital).
 */
@Service
public class SavingsPlanService {

    /** At most this many savings rates are compared side by side. */
    public static final int MAX_RATES = 4;

    private final SavingsPlanRepository repository;
    private final StandingOrderRepository orders;
    private final AccountService accounts;
    private final LedgerQueries ledger;
    private final PlanningClock clock;

    SavingsPlanService(
            SavingsPlanRepository repository,
            StandingOrderRepository orders,
            AccountService accounts,
            LedgerQueries ledger,
            PlanningClock clock) {
        this.repository = repository;
        this.orders = orders;
        this.accounts = accounts;
        this.ledger = ledger;
        this.clock = clock;
    }

    /**
     * @param etfs in {@code position} order
     * @param startCapital booked balance today of all open private depots, not below 0 (no prices before WP-49)
     */
    public record Overview(List<SavingsPlanEtf> etfs, SavingsRate savingsRate, Money startCapital) {}

    /** @param amounts one per ETF, in list order; they add up to {@code rate} */
    public record Allocation(Money rate, List<SavingsPlanEtf> etfs, List<Money> amounts) {}

    @Transactional(readOnly = true)
    public Overview overview() {
        LocalDate today = clock.today();
        Set<Long> depots = openPrivateDepots();
        SavingsRate rate = SavingsRate.from(orders.findAll(), depots, today);
        Map<Long, Money> balances = ledger.balances(today);
        Money balance = Money.sum(
                depots.stream().map(id -> balances.getOrDefault(id, Money.ZERO)).toList());
        return new Overview(repository.findAll(), rate, balance.isNegative() ? Money.ZERO : balance);
    }

    /** Replaces the whole list (one transaction): checked as a whole, saved completely or not at all. */
    @Transactional
    public List<SavingsPlanEtf> replace(List<SavingsPlanEtf> etfs) {
        List<SavingsPlanEtf> checked = SavingsPlan.check(etfs, repository.ids());
        repository.replaceAll(checked);
        return repository.findAll();
    }

    /** The savings rate split into € per ETF (FR-ETF-2). The list must be at 100,0 %. */
    @Transactional(readOnly = true)
    public Allocation allocation(Money rate) {
        List<SavingsPlanEtf> etfs = repository.findAll();
        return new Allocation(rate, etfs, SavingsPlan.allocate(rate, etfs));
    }

    /** Compound interest for 1 to {@value #MAX_RATES} savings rates at the same start capital and return. */
    public List<CompoundInterest> compound(Money start, int returnPermille, List<Money> rates) {
        if (start.isNegative()) {
            throw new SavingsPlanViolation("start", "Das Startkapital darf nicht negativ sein.");
        }
        if (returnPermille < CompoundInterest.MIN_RETURN_PERMILLE
                || returnPermille > CompoundInterest.MAX_RETURN_PERMILLE) {
            throw new SavingsPlanViolation("return", "Die Rendite muss zwischen −10,0 und 20,0 % liegen.");
        }
        if (rates.isEmpty() || rates.size() > MAX_RATES) {
            throw new SavingsPlanViolation("rates", "Bitte 1 bis " + MAX_RATES + " Sparraten angeben.");
        }
        if (rates.stream().anyMatch(Money::isNegative)) {
            throw new SavingsPlanViolation("rates", "Eine Sparrate darf nicht negativ sein.");
        }
        return rates.stream()
                .map(rate -> CompoundInterest.compute(start, returnPermille, rate))
                .toList();
    }

    private Set<Long> openPrivateDepots() {
        return accounts.list().stream()
                .filter(a -> a.kind() == AccountKind.BROKERAGE && a.scope() == AccountScope.PRIVATE && !a.isClosed())
                .map(AccountDetails::id)
                .collect(Collectors.toSet());
    }
}
