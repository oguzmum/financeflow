package financeflow.portfolio.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The rules of a depot's position list and of a valuation (ADR-0011 §1, WP-49). Each violation names the request
 * field it belongs to; the first one wins, in list order.
 */
public final class Holdings {

    /** At most this many positions per depot, archived ones included. */
    public static final int MAX_POSITIONS = 50;

    /** Units: up to 12 digits before and 6 after the decimal point ({@code numeric(18,6)}). */
    private static final int UNITS_SCALE = 6;

    private static final int UNITS_INTEGER_DIGITS = 12;

    private static final DateTimeFormatter GERMAN_DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu");

    private Holdings() {}

    /** A savings plan ETF a position can link to: its name and ISIN are the position's defaults. */
    public record EtfRef(long id, String name, String isin) {}

    /**
     * Checks a depot's complete new position list and returns it normalized. A linked ETF fills in a blank name and
     * ISIN.
     *
     * @param storedIds ids of the depot's stored positions; any other id is rejected
     * @param withLines stored positions that have valuation lines: they may be archived, not removed
     * @param etfs the savings plan's ETFs by id
     */
    public static List<Position> checkPositions(
            List<Position> positions, Set<Long> storedIds, Set<Long> withLines, Map<Long, EtfRef> etfs) {
        if (positions.size() > MAX_POSITIONS) {
            throw new PortfolioViolation(
                    "positions", "Höchstens " + MAX_POSITIONS + " Positionen pro Depot (archivierte mitgezählt).");
        }
        List<Position> normalized = new ArrayList<>(positions.size());
        Map<String, String> names = new HashMap<>();
        Map<String, String> isins = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        Set<Long> linked = new HashSet<>();
        for (int i = 0; i < positions.size(); i++) {
            String field = "positions[" + i + "]";
            Position p = positions.get(i).normalized();
            if (p.id() != null && (!storedIds.contains(p.id()) || !ids.add(p.id()))) {
                throw new PortfolioViolation(field + ".id", "Diese Position gibt es nicht mehr. Bitte neu laden.");
            }
            if (p.savingsPlanEtfId() != null) {
                EtfRef etf = etfs.get(p.savingsPlanEtfId());
                if (etf == null) {
                    throw new PortfolioViolation(
                            field + ".savingsPlanEtfId", "Dieses ETF gibt es im Sparplan nicht mehr. Bitte neu laden.");
                }
                if (!linked.add(etf.id())) {
                    throw new PortfolioViolation(
                            field + ".savingsPlanEtfId",
                            "„" + etf.name() + "“ ist schon mit einer anderen Position verknüpft.");
                }
                p = new Position(
                        p.id(),
                        p.name() == null || p.name().isEmpty() ? etf.name() : p.name(),
                        p.isin() == null ? etf.isin() : p.isin(),
                        p.savingsPlanEtfId(),
                        p.archived());
            }
            checkName(p, field, names);
            checkIsin(p, field, isins);
            normalized.add(p);
        }
        for (long stored : storedIds) {
            if (!ids.contains(stored) && withLines.contains(stored)) {
                throw new PortfolioViolation(
                        "positions",
                        "Eine Position mit Werten in Stichtagen kann nicht gelöscht werden. Bitte archivieren.");
            }
        }
        return normalized;
    }

    /** Name 1–60 characters, unique in the list ignoring case; the map collects the names seen so far. */
    public static void checkName(Position p, String field, Map<String, String> names) {
        if (p.name() == null || p.name().isEmpty()) {
            throw new PortfolioViolation(field + ".name", "Bitte einen Namen eingeben.");
        }
        if (p.name().length() > Position.NAME_MAX) {
            throw new PortfolioViolation(field + ".name", "Der Name ist länger als " + Position.NAME_MAX + " Zeichen.");
        }
        if (names.putIfAbsent(p.name().toLowerCase(Locale.ROOT), p.name()) != null) {
            throw new PortfolioViolation(field + ".name", "Die Position „" + p.name() + "“ gibt es schon im Depot.");
        }
    }

    /** ISIN optional, with a valid check digit, unique in the list; the map collects the ISINs seen so far. */
    public static void checkIsin(Position p, String field, Map<String, String> isins) {
        if (p.isin() == null) {
            return;
        }
        if (!Position.Isin.isValid(p.isin())) {
            throw new PortfolioViolation(
                    field + ".isin",
                    "„" + p.isin() + "“ ist keine gültige ISIN (12 Zeichen: Länderkürzel, 9 Buchstaben oder Ziffern,"
                            + " Prüfziffer).");
        }
        String other = isins.putIfAbsent(p.isin(), p.name());
        if (other != null) {
            throw new PortfolioViolation(field + ".isin", "Die ISIN " + p.isin() + " steht schon bei „" + other + "“.");
        }
    }

    /**
     * Checks a valuation before it is saved.
     *
     * @param positions the depot's positions by id (archived ones too)
     * @param previous the depot's valuation before {@code valuation}'s date (not itself), {@code null} if none
     * @param otherDates dates of the depot's other valuations
     */
    public static void checkValuation(
            Valuation valuation,
            LocalDate today,
            Map<Long, Position> positions,
            Valuation previous,
            Set<LocalDate> otherDates) {
        if (valuation.date() == null) {
            throw new PortfolioViolation("date", "Bitte ein Datum angeben.");
        }
        if (valuation.date().isAfter(today)) {
            throw new PortfolioViolation("date", "Ein Stichtag kann nicht in der Zukunft liegen.");
        }
        if (otherDates.contains(valuation.date())) {
            throw new PortfolioViolation(
                    "date", "Für den " + GERMAN_DATE.format(valuation.date()) + " gibt es schon einen Stichtag.");
        }
        if (valuation.note() != null && valuation.note().length() > Valuation.NOTE_MAX) {
            throw new PortfolioViolation("note", "Die Notiz ist länger als " + Valuation.NOTE_MAX + " Zeichen.");
        }
        if (valuation.lines().size() > MAX_POSITIONS) {
            throw new PortfolioViolation("lines", "Höchstens " + MAX_POSITIONS + " Positionen pro Stichtag.");
        }
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < valuation.lines().size(); i++) {
            Valuation.Line line = valuation.lines().get(i);
            String field = "lines[" + i + "]";
            Position position = positions.get(line.positionId());
            if (position == null) {
                throw new PortfolioViolation(
                        field + ".positionId", "Diese Position gehört nicht zu diesem Depot. Bitte neu laden.");
            }
            if (!seen.add(line.positionId())) {
                throw new PortfolioViolation(
                        field + ".positionId", "„" + position.name() + "“ steht zweimal im Stichtag.");
            }
            if (position.archived()
                    && (previous == null || previous.line(line.positionId()).isEmpty())) {
                throw new PortfolioViolation(
                        field + ".positionId",
                        "„" + position.name() + "“ ist archiviert und war im vorherigen Stichtag nicht dabei.");
            }
            checkLine(line, field);
        }
    }

    private static void checkLine(Valuation.Line line, String field) {
        if (line.value() == null || line.value().isNegative()) {
            throw new PortfolioViolation(field + ".value", "Der Wert darf nicht negativ sein.");
        }
        BigDecimal units = line.units();
        if (units != null) {
            if (units.signum() <= 0) {
                throw new PortfolioViolation(field + ".units", "Die Stückzahl muss größer als 0 sein.");
            }
            BigDecimal stripped = units.stripTrailingZeros();
            if (stripped.scale() > UNITS_SCALE || stripped.precision() - stripped.scale() > UNITS_INTEGER_DIGITS) {
                throw new PortfolioViolation(
                        field + ".units", "Die Stückzahl darf höchstens " + UNITS_SCALE + " Nachkommastellen haben.");
            }
        }
    }
}
