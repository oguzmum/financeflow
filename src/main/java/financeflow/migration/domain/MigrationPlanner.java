package financeflow.migration.domain;

import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.shared.Money;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Steps 4-8 of the migration pipeline (ADR-0008 §2), pure logic without a database: apply the ignore list, classify,
 * pair transfers, map names. Collects every problem instead of stopping at the first.
 *
 * <ul>
 *   <li><b>Classify</b> (ADR-0002 rule 7): {@code Exp.}/{@code Income} → expense/income; both forms of
 *       {@code Modified Bal.} → correction (increase for {@code Income}/{@code Income Balance}, decrease otherwise);
 *       {@code Transfer-Out}/{@code Transfer-In} → transfer halves.
 *   <li><b>Pair</b> (CSV spec §3.1): {@code Out.Period = In.Period ∧ Out.Accounts = In.Category ∧ Out.Category =
 *       In.Accounts ∧ Out.EUR = In.EUR}. Halves with the same key are interchangeable, so they pair in file order. An
 *       unpaired half is a problem; the migration never invents the other half.
 *   <li><b>Map</b>: accounts and categories through {@link SourceMapping}; unmapped names are problems, once per name,
 *       plus paste-ready YAML.
 * </ul>
 */
public final class MigrationPlanner {

    private MigrationPlanner() {}

    /** The first import (ADR-0008): mappings and ignore list from the file, no period check. */
    public static PlanResult plan(SourceReadResult source, MigrationFile file) {
        return plan(source, new SourceMapping(file), file, file.ignore(), true, null);
    }

    /**
     * Plans an import (ADR-0013).
     *
     * @param file the migration file of a first import, {@code null} for a later one
     * @param ignore lines to skip with a reason
     * @param reportStaleIgnores whether an ignore entry without a matching line is a problem (only for the file, where
     *     the export is the full history)
     * @param period the file's period: rows outside are problems; {@code null} for no check
     */
    public static PlanResult plan(
            SourceReadResult source,
            SourceMapping mapping,
            MigrationFile file,
            List<IgnoreRule> ignore,
            boolean reportStaleIgnores,
            ImportPeriod period) {
        List<ImportProblem> problems = new ArrayList<>();

        // 8. Ignore list (applied first: an ignored line needs no mapping, and may even be invalid)
        Map<String, IgnoreRule> ignoreByRaw = new LinkedHashMap<>();
        ignore.forEach(rule -> ignoreByRaw.put(rule.raw(), rule));
        Set<String> usedIgnores = new HashSet<>();
        List<IgnoredLine> ignored = new ArrayList<>();
        List<SourceRow> rows = new ArrayList<>();
        for (SourceRow row : source.rows()) {
            IgnoreRule rule = ignoreByRaw.get(row.raw());
            if (rule != null) {
                ignored.add(new IgnoredLine(
                        row.lineNo(),
                        row.raw(),
                        rule.reason(),
                        row.record().period().toLocalDate()));
                usedIgnores.add(row.raw());
            } else {
                rows.add(row);
            }
        }
        for (SourceProblem problem : source.problems()) {
            IgnoreRule rule = problem.raw() == null ? null : ignoreByRaw.get(problem.raw());
            if (rule != null) {
                ignored.add(new IgnoredLine(problem.lineNo(), problem.raw(), rule.reason(), null));
                usedIgnores.add(problem.raw());
            } else if (problem.isWholeFile()) {
                problem.reasons().forEach(r -> problems.add(ImportProblem.general(Type.FILE, "CSV: " + r)));
            } else {
                problems.add(
                        new ImportProblem(Type.INVALID_LINE, problem.lineNo(), String.join("; ", problem.reasons())));
            }
        }
        ignoreByRaw.keySet().stream()
                .filter(raw -> reportStaleIgnores && !usedIgnores.contains(raw))
                .forEach(raw -> problems.add(ImportProblem.general(
                        Type.STALE_IGNORE,
                        "an ignore entry matches no line of this export (reason: '"
                                + ignoreByRaw.get(raw).reason() + "'); remove it or fix its raw text")));

        // Period (ADR-0013 §2): the file is the truth for its period, so every row must lie inside it
        if (period != null) {
            rows.removeIf(row -> {
                if (period.contains(row.record().period().toLocalDate())) {
                    return false;
                }
                problems.add(new ImportProblem(
                        Type.OUT_OF_PERIOD,
                        row.lineNo(),
                        "Die Zeile vom " + Months.date(row.record().period().toLocalDate())
                                + " liegt außerhalb des Zeitraums " + Months.date(period.from()) + " bis "
                                + Months.date(period.to()) + " aus dem Dateinamen."));
                return true;
            });
        }

        // 6. Map: unmapped names are reported once each, with YAML to paste
        Unmapped unmapped = mapping.unmapped(rows);
        Map<String, Integer> accountRows = new LinkedHashMap<>();
        Map<SourceKey, Integer> categoryRows = new LinkedHashMap<>();
        for (SourceRow row : rows) {
            SourceRecord r = row.record();
            if (unmapped.accounts().contains(r.account())) {
                accountRows.merge(r.account(), 1, Integer::sum);
            }
            if (r.isTransfer() && unmapped.accounts().contains(r.category())) {
                accountRows.merge(r.category(), 1, Integer::sum);
            }
            if (r.needsCategoryMapping() && unmapped.categories().contains(SourceKey.of(r))) {
                categoryRows.merge(SourceKey.of(r), 1, Integer::sum);
            }
        }
        unmapped.accounts()
                .forEach(name -> problems.add(
                        ImportProblem.general(Type.UNMAPPED_ACCOUNT, "account '" + name + "' isn't mapped")));
        unmapped.categories()
                .forEach(key -> problems.add(ImportProblem.general(
                        Type.UNMAPPED_CATEGORY,
                        "'" + key.type().label() + "' category '" + key.category() + "'"
                                + (key.subcategory() == null ? "" : " / '" + key.subcategory() + "'")
                                + " isn't mapped")));

        // 4./5. Classify and pair
        List<PlannedBooking> bookings = new ArrayList<>();
        Map<TransferKey, List<SourceRow>> outs = new LinkedHashMap<>();
        Map<TransferKey, List<SourceRow>> ins = new LinkedHashMap<>();
        for (SourceRow row : rows) {
            SourceRecord r = row.record();
            switch (r.type()) {
                case TRANSFER_OUT ->
                    outs.computeIfAbsent(TransferKey.ofOut(r), k -> new ArrayList<>())
                            .add(row);
                case TRANSFER_IN ->
                    ins.computeIfAbsent(TransferKey.ofIn(r), k -> new ArrayList<>())
                            .add(row);
                default -> single(row, mapping).ifPresent(bookings::add);
            }
        }
        pairTransfers(outs, ins, mapping, bookings, problems);

        if (!problems.isEmpty()) {
            return new PlanResult(null, sorted(problems), unmapped.toYaml(), unmapped, accountRows, categoryRows);
        }
        bookings.sort(Comparator.comparingInt(b -> b.sources().getFirst().lineNo()));
        ignored.sort(Comparator.comparingInt(IgnoredLine::lineNo));
        MigrationPlan plan = new MigrationPlan(file, bookings, ignored, source.dataLines());
        if (plan.coveredLines() != plan.dataLines()) {
            // Can't happen if the steps above are right; checked because QA-2 is the top quality goal
            return new PlanResult(
                    null,
                    List.of(ImportProblem.general(
                            Type.FILE,
                            "internal: " + plan.coveredLines() + " of " + plan.dataLines() + " lines accounted for")),
                    "",
                    unmapped,
                    Map.of(),
                    Map.of());
        }
        return new PlanResult(plan, List.of(), "", unmapped, Map.of(), Map.of());
    }

    /** Income, expense or correction; empty if a name is unmapped (already reported). */
    private static Optional<PlannedBooking> single(SourceRow row, SourceMapping mapping) {
        SourceRecord r = row.record();
        Optional<String> account = mapping.account(r.account());
        if (account.isEmpty()) {
            return Optional.empty();
        }
        if (r.isBalanceCorrection()) {
            boolean up = r.type() == SourceType.INCOME_BALANCE || r.type() == SourceType.INCOME;
            return Optional.of(new PlannedBooking(
                    BookingKind.CORRECTION,
                    r.period().toLocalDate(),
                    r.amount(),
                    account.get(),
                    null,
                    null,
                    up ? CorrectionDirection.INCREASE : CorrectionDirection.DECREASE,
                    r.note(),
                    r.description(),
                    List.of(row)));
        }
        return mapping.category(SourceKey.of(r))
                .map(category -> new PlannedBooking(
                        r.type() == SourceType.INCOME ? BookingKind.INCOME : BookingKind.EXPENSE,
                        r.period().toLocalDate(),
                        r.amount(),
                        account.get(),
                        null,
                        category,
                        null,
                        r.note(),
                        r.description(),
                        List.of(row)));
    }

    private static void pairTransfers(
            Map<TransferKey, List<SourceRow>> outs,
            Map<TransferKey, List<SourceRow>> ins,
            SourceMapping mapping,
            List<PlannedBooking> bookings,
            List<ImportProblem> problems) {
        Set<TransferKey> keys = new HashSet<>(outs.keySet());
        keys.addAll(ins.keySet());
        for (TransferKey key : keys) {
            List<SourceRow> outRows = outs.getOrDefault(key, List.of());
            List<SourceRow> inRows = ins.getOrDefault(key, List.of());
            int pairs = Math.min(outRows.size(), inRows.size());
            for (int i = 0; i < pairs; i++) {
                transfer(outRows.get(i), inRows.get(i), mapping, problems).ifPresent(bookings::add);
            }
            Stream.concat(outRows.stream().skip(pairs), inRows.stream().skip(pairs))
                    .forEach(row -> problems.add(new ImportProblem(
                            Type.UNPAIRED_TRANSFER,
                            row.lineNo(),
                            row.record().type().label() + " has no matching other half (same time, mirrored"
                                    + " accounts, same amount)")));
        }
    }

    private static Optional<PlannedBooking> transfer(
            SourceRow out, SourceRow in, SourceMapping mapping, List<ImportProblem> problems) {
        SourceRecord o = out.record();
        SourceRecord i = in.record();
        Optional<String> from = mapping.account(o.account());
        Optional<String> to = mapping.account(o.category());
        if (from.isEmpty() || to.isEmpty()) {
            return Optional.empty(); // unmapped, already reported
        }
        if (from.get().equals(to.get())) {
            problems.add(new ImportProblem(
                    Type.TRANSFER_TO_SELF,
                    out.lineNo(),
                    "transfer from '" + o.account() + "' to '" + o.category() + "' ends up on the same account '"
                            + from.get() + "'"));
            return Optional.empty();
        }
        return Optional.of(new PlannedBooking(
                BookingKind.TRANSFER,
                o.period().toLocalDate(),
                o.amount(),
                from.get(),
                to.get(),
                null,
                null,
                firstNonNull(o.note(), i.note()),
                firstNonNull(o.description(), i.description()),
                Stream.of(out, in)
                        .sorted(Comparator.comparingInt(SourceRow::lineNo))
                        .toList()));
    }

    /** Both halves normally carry the same note; take the outgoing side's, else the incoming side's. */
    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    private static List<ImportProblem> sorted(List<ImportProblem> problems) {
        return problems.stream()
                .sorted(Comparator.comparing(ImportProblem::type)
                        .thenComparing(ImportProblem::lineNo, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    /** What both halves of one transfer have in common: time, source and target account, amount. */
    private record TransferKey(LocalDateTime period, String from, String to, Money amount) {

        static TransferKey ofOut(SourceRecord r) {
            return new TransferKey(r.period(), r.account(), r.category(), r.amount());
        }

        static TransferKey ofIn(SourceRecord r) {
            return new TransferKey(r.period(), r.category(), r.account(), r.amount());
        }
    }
}
