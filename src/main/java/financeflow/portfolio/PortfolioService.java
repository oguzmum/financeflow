package financeflow.portfolio;

import financeflow.ledger.AccountService;
import financeflow.ledger.LedgerQueries;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountScope;
import financeflow.portfolio.domain.Holdings;
import financeflow.portfolio.domain.MarketValue;
import financeflow.portfolio.domain.MarketValues;
import financeflow.portfolio.domain.PortfolioRepository;
import financeflow.portfolio.domain.PortfolioViolation;
import financeflow.portfolio.domain.Position;
import financeflow.portfolio.domain.Valuation;
import financeflow.portfolio.domain.ValuationAnalysis;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases of the depot page (WP-49) and the market value API for the other modules (ADR-0011 §3): positions,
 * valuations, and the market value of many depots at many dates in one call.
 */
@Service
public class PortfolioService {

    /** "Today" is the date in Europe/Berlin, like planning and reporting. */
    public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private final PortfolioRepository repository;
    private final AccountService accounts;
    private final LedgerQueries ledger;
    private final Clock clock;

    PortfolioService(
            PortfolioRepository repository,
            AccountService accounts,
            LedgerQueries ledger,
            ObjectProvider<Clock> clock) {
        this.repository = repository;
        this.accounts = accounts;
        this.ledger = ledger;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }

    // --- API for reporting and planning
    // -------------------------------------------------------------------------------

    /**
     * Market values of {@code accountIds} at each of {@code dates} (end of day), ADR-0011 §2. One query for the
     * valuations and one ledger query for the booked balances, whatever the number of accounts and dates. An account
     * that isn't a brokerage account or has no valuation gets its booked balance.
     */
    @Transactional(readOnly = true)
    public MarketValues marketValues(Collection<Long> accountIds, Collection<LocalDate> dates) {
        if (accountIds.isEmpty() || dates.isEmpty()) {
            return MarketValues.compute(List.of(), List.of(), Map.of(), Map.of());
        }
        LocalDate last = dates.stream().max(Comparator.naturalOrder()).orElseThrow();
        return MarketValues.compute(
                accountIds, dates, repository.valuationTotals(accountIds), ledger.balanceTimelines(accountIds, last));
    }

    /**
     * Actual shares of the savings plan's ETFs (WP-46 "Ist-%"): the values of the linked positions in the latest
     * valuation of each of {@code depots}, summed per ETF, as ‰ of the linked positions only (largest remainder).
     *
     * @param permilleByEtf empty if no depot has a valuation with a linked position
     * @param asOf the latest of the valuation dates used; {@code null} if none
     */
    public record ActualShares(Map<Long, Integer> permilleByEtf, LocalDate asOf) {}

    @Transactional(readOnly = true)
    public ActualShares actualShares(Collection<Long> depots) {
        Map<Long, List<Valuation>> valuations = repository.valuations(depots);
        Map<Long, List<Position>> positions = repository.positions(depots);
        Map<Long, Money> sums = new LinkedHashMap<>();
        LocalDate asOf = null;
        for (long depot : depots) {
            List<Valuation> own = valuations.getOrDefault(depot, List.of());
            if (own.isEmpty()) {
                continue;
            }
            Valuation latest = own.getLast();
            Map<Long, Long> links = positions.getOrDefault(depot, List.of()).stream()
                    .filter(p -> p.savingsPlanEtfId() != null)
                    .collect(Collectors.toMap(Position::id, Position::savingsPlanEtfId));
            for (Valuation.Line line : latest.lines()) {
                Long etf = links.get(line.positionId());
                if (etf != null) {
                    sums.merge(etf, line.value(), Money::plus);
                    asOf = asOf == null || latest.date().isAfter(asOf) ? latest.date() : asOf;
                }
            }
        }
        return new ActualShares(ValuationAnalysis.shares(sums), asOf);
    }

    /** Per savings plan ETF the number of positions linked to it (WP-46 delete confirm). */
    @Transactional(readOnly = true)
    public Map<Long, Integer> linkedPositions() {
        return repository.linkedPositions();
    }

    // --- page
    // ---------------------------------------------------------------------------------------------------------

    /**
     * A valuation with its figures.
     *
     * @param atDate market value (= the valuation's total) and booked balance at its date
     * @param previousDate the depot's valuation before it, {@code null} for the first
     * @param lines per position: share, change since the previous valuation, price
     */
    public record ValuationView(
            Valuation valuation, MarketValue atDate, LocalDate previousDate, List<ValuationAnalysis.Line> lines) {}

    /**
     * One depot of the page.
     *
     * @param today market value and booked balance today
     * @param positions in list order, archived ones too
     * @param latest the latest valuation, {@code null} without any
     * @param valuations number of valuations
     */
    public record Depot(
            AccountDetails account,
            MarketValue today,
            List<Position> positions,
            ValuationView latest,
            int valuations) {}

    /** The brokerage accounts of {@code scope}: the open ones, plus closed ones with valuations. */
    @Transactional(readOnly = true)
    public List<Depot> overview(AccountScope scope) {
        List<AccountDetails> brokerage = accounts.list().stream()
                .filter(a -> a.kind() == AccountKind.BROKERAGE && a.scope() == scope)
                .toList();
        List<Long> ids = brokerage.stream().map(AccountDetails::id).toList();
        Map<Long, List<Valuation>> valuations = repository.valuations(ids);
        Map<Long, List<Position>> positions = repository.positions(ids);
        LocalDate today = today();
        Set<LocalDate> dates = new TreeSet<>();
        dates.add(today);
        valuations.values().forEach(list -> list.forEach(v -> dates.add(v.date())));
        MarketValues values = marketValues(ids, dates);

        List<Depot> depots = new ArrayList<>();
        for (AccountDetails account : brokerage) {
            List<Valuation> own = valuations.getOrDefault(account.id(), List.of());
            if (account.isClosed() && own.isEmpty()) {
                continue;
            }
            List<Position> list = positions.getOrDefault(account.id(), List.of());
            ValuationView latest = own.isEmpty() ? null : view(own, own.size() - 1, list, values);
            depots.add(new Depot(account, values.at(account.id(), today), list, latest, own.size()));
        }
        return depots;
    }

    @Transactional(readOnly = true)
    public List<Position> positions(long accountId) {
        depot(accountId);
        return repository.positions(List.of(accountId)).getOrDefault(accountId, List.of());
    }

    /** Replaces the depot's whole position list (one transaction), position ids kept. */
    @Transactional
    public List<Position> replacePositions(long accountId, List<Position> positions) {
        depot(accountId);
        Set<Long> stored = positions(accountId).stream().map(Position::id).collect(Collectors.toSet());
        List<Position> checked = Holdings.checkPositions(
                positions, stored, repository.positionIdsWithLines(accountId), repository.etfs());
        repository.replacePositions(accountId, checked);
        return positions(accountId);
    }

    /** The depot's valuations, newest first, each with market value, booked balance and gain at its date. */
    @Transactional(readOnly = true)
    public List<ValuationView> valuations(long accountId) {
        depot(accountId);
        List<Valuation> own = repository.valuations(List.of(accountId)).getOrDefault(accountId, List.of());
        List<Position> list = positions(accountId);
        MarketValues values = marketValues(
                List.of(accountId), own.stream().map(Valuation::date).toList());
        List<ValuationView> views = new ArrayList<>();
        for (int i = own.size() - 1; i >= 0; i--) {
            views.add(view(own, i, list, values));
        }
        return views;
    }

    @Transactional(readOnly = true)
    public ValuationView valuation(long id) {
        Valuation valuation = repository
                .valuation(id)
                .orElseThrow(() -> PortfolioViolation.notFound("Den Stichtag " + id + " gibt es nicht."));
        return find(valuation.accountId(), id);
    }

    /**
     * One line of a valuation to save.
     *
     * @param positionId an existing position of the depot, or {@code null} for a new one named {@code name}
     * @param name the new position's name ({@code positionId} {@code null} only)
     * @param isin the new position's ISIN, optional
     */
    public record LineInput(Long positionId, String name, String isin, Money value, BigDecimal units) {}

    public record ValuationInput(LocalDate date, Money cash, String note, List<LineInput> lines) {}

    @Transactional
    public ValuationView create(long accountId, ValuationInput input) {
        depot(accountId);
        Valuation valuation = save(accountId, null, input);
        return find(accountId, repository.insertValuation(valuation));
    }

    @Transactional
    public ValuationView update(long id, ValuationInput input) {
        Valuation stored = repository
                .valuation(id)
                .orElseThrow(() -> PortfolioViolation.notFound("Den Stichtag " + id + " gibt es nicht."));
        Valuation valuation = save(stored.accountId(), id, input);
        repository.updateValuation(valuation);
        return find(stored.accountId(), id);
    }

    @Transactional
    public void delete(long id) {
        if (repository.valuation(id).isEmpty()) {
            throw PortfolioViolation.notFound("Den Stichtag " + id + " gibt es nicht.");
        }
        repository.deleteValuation(id);
    }

    /**
     * A new valuation's form, prefilled from the previous one.
     *
     * @param existingId the depot's valuation on {@code date}, if there is one (the page opens it instead)
     * @param previous the depot's latest valuation before {@code date}, {@code null} if none
     * @param booked the booked balance at {@code date}
     * @param cash the cash of the valuation on the date, else of {@code previous}, else 0
     * @param lines the active positions, plus archived ones in the valuation the values come from, in list order
     */
    public record Draft(
            long accountId,
            LocalDate date,
            Long existingId,
            Valuation previous,
            Money booked,
            Money cash,
            List<DraftLine> lines) {}

    /**
     * @param value the value in the valuation on the date if there is one, else in the previous one; 0 if not in it
     * @param units the units from the same valuation, {@code null} if none
     * @param inPrevious whether the position is in that valuation
     */
    public record DraftLine(Position position, Money value, BigDecimal units, boolean inPrevious) {}

    @Transactional(readOnly = true)
    public Draft draft(long accountId, LocalDate date) {
        depot(accountId);
        LocalDate day = date == null ? today() : date;
        List<Valuation> own = repository.valuations(List.of(accountId)).getOrDefault(accountId, List.of());
        Valuation stored =
                own.stream().filter(v -> v.date().equals(day)).findFirst().orElse(null);
        Valuation previous = own.stream()
                .filter(v -> v.date().isBefore(day))
                .reduce((a, b) -> b)
                .orElse(null);
        // A date that already has a valuation opens that one; otherwise the previous one prefills the form
        Valuation base = stored != null ? stored : previous;
        List<DraftLine> lines = new ArrayList<>();
        for (Position p : positions(accountId)) {
            Valuation.Line line = base == null ? null : base.line(p.id()).orElse(null);
            if (p.archived() && line == null) {
                continue;
            }
            lines.add(new DraftLine(
                    p, line == null ? Money.ZERO : line.value(), line == null ? null : line.units(), line != null));
        }
        Money booked = marketValues(List.of(accountId), List.of(day))
                .at(accountId, day)
                .booked();
        return new Draft(
                accountId,
                day,
                stored == null ? null : stored.id(),
                previous,
                booked,
                base == null ? Money.ZERO : base.cash(),
                lines);
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    /** Checks the input, creates the new positions it names and returns the valuation to store. */
    private Valuation save(long accountId, Long id, ValuationInput input) {
        List<Valuation> others = repository.valuations(List.of(accountId)).getOrDefault(accountId, List.of()).stream()
                .filter(v -> !Objects.equals(v.id(), id))
                .toList();
        Map<Long, Position> positions = positions(accountId).stream()
                .collect(Collectors.toMap(Position::id, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        List<Valuation.Line> lines = new ArrayList<>();
        List<LineInput> inputs = input.lines() == null ? List.of() : input.lines();
        Map<String, String> names = new HashMap<>();
        Map<String, String> isins = new HashMap<>();
        positions.values().forEach(p -> {
            names.put(p.name().toLowerCase(java.util.Locale.ROOT), p.name());
            if (p.isin() != null) {
                isins.put(p.isin(), p.name());
            }
        });
        int count = positions.size();
        for (int i = 0; i < inputs.size(); i++) {
            LineInput in = inputs.get(i);
            Long positionId = in.positionId();
            if (positionId == null) {
                if (++count > Holdings.MAX_POSITIONS) {
                    throw new PortfolioViolation(
                            "lines[" + i + "].name",
                            "Höchstens " + Holdings.MAX_POSITIONS + " Positionen pro Depot (archivierte mitgezählt).");
                }
                Position created = new Position(null, in.name(), in.isin(), null, false).normalized();
                Holdings.checkName(created, "lines[" + i + "]", names);
                Holdings.checkIsin(created, "lines[" + i + "]", isins);
                positionId = repository.appendPosition(accountId, created);
                positions.put(positionId, new Position(positionId, created.name(), created.isin(), null, false));
            }
            lines.add(new Valuation.Line(positionId, in.value() == null ? Money.ZERO : in.value(), in.units()));
        }
        String note = input.note() == null || input.note().isBlank()
                ? null
                : input.note().strip();
        Valuation valuation = new Valuation(
                id, accountId, input.date(), input.cash() == null ? Money.ZERO : input.cash(), note, lines);
        Valuation previous = input.date() == null
                ? null
                : others.stream()
                        .filter(v -> v.date().isBefore(input.date()))
                        .reduce((a, b) -> b)
                        .orElse(null);
        Set<LocalDate> otherDates = new HashSet<>();
        others.forEach(v -> otherDates.add(v.date()));
        Holdings.checkValuation(valuation, today(), positions, previous, otherDates);
        return valuation;
    }

    private ValuationView find(long accountId, long id) {
        List<Valuation> own = repository.valuations(List.of(accountId)).getOrDefault(accountId, List.of());
        MarketValues values = marketValues(
                List.of(accountId), own.stream().map(Valuation::date).toList());
        List<Position> list = positions(accountId);
        for (int i = 0; i < own.size(); i++) {
            if (own.get(i).id() == id) {
                return view(own, i, list, values);
            }
        }
        throw PortfolioViolation.notFound("Den Stichtag " + id + " gibt es nicht.");
    }

    private static ValuationView view(List<Valuation> own, int index, List<Position> positions, MarketValues values) {
        Valuation valuation = own.get(index);
        Valuation previous = index == 0 ? null : own.get(index - 1);
        return new ValuationView(
                valuation,
                values.at(valuation.accountId(), valuation.date()),
                previous == null ? null : previous.date(),
                ValuationAnalysis.analyse(
                        valuation,
                        previous,
                        positions.stream().map(Position::id).toList()));
    }

    /** @throws PortfolioViolation 404 for an unknown account, 400 for one that isn't a brokerage account */
    private AccountDetails depot(long accountId) {
        AccountDetails account = accounts.list().stream()
                .filter(a -> a.id() == accountId)
                .findFirst()
                .orElseThrow(() -> PortfolioViolation.notFound("Das Konto " + accountId + " gibt es nicht."));
        if (account.kind() != AccountKind.BROKERAGE) {
            throw new PortfolioViolation(
                    "account", "„" + account.name() + "“ ist kein Depot. Stichtage gibt es nur für Depotkonten.");
        }
        return account;
    }
}
