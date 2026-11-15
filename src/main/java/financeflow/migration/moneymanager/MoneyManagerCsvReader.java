package financeflow.migration.moneymanager;

import financeflow.migration.domain.SourceProblem;
import financeflow.migration.domain.SourceReadResult;
import financeflow.migration.domain.SourceReader;
import financeflow.migration.domain.SourceRecord;
import financeflow.migration.domain.SourceRow;
import financeflow.migration.domain.SourceType;
import financeflow.shared.Money;
import financeflow.shared.MoneyFormat;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Adapter for the Money Manager CSV export, following docs/import/money-manager-csv.md exactly: UTF-8 without BOM,
 * {@code ;} without quoting, CRLF, 12 fields, header first, no newline at the end.
 *
 * <p>Parse, don't validate: every data line either becomes a fully typed {@link SourceRecord} or a
 * {@link SourceProblem} listing all its defects. Nothing downstream has to re-check the format.
 *
 * <p>Normalization: text fields are trimmed and put into Unicode NFC (so a name typed on a Mac matches the export);
 * empty optional fields become {@code null}. The raw line is kept untouched for lineage and {@code ignore} matching.
 */
@Component
class MoneyManagerCsvReader implements SourceReader {

    static final String HEADER =
            "Period;Accounts;Category;Subcategory;Note;EUR;Income/Expense;Tag;Description;Amount;Currency;Accounts";

    private static final String LINE_END = "\r\n";
    private static final int FIELDS = 12;
    private static final DateTimeFormatter PERIOD =
            DateTimeFormatter.ofPattern("dd.MM.uuuu, HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

    // Column positions (CSV spec §2)
    private static final int PERIOD_COL = 0;
    private static final int ACCOUNT = 1;
    private static final int CATEGORY = 2;
    private static final int SUBCATEGORY = 3;
    private static final int NOTE = 4;
    private static final int EUR = 5;
    private static final int TYPE = 6;
    private static final int TAG = 7;
    private static final int DESCRIPTION = 8;
    private static final int AMOUNT = 9;
    private static final int CURRENCY = 10;
    private static final int ACCOUNT_AMOUNT = 11;

    @Override
    public SourceReadResult read(byte[] content) {
        Optional<String> text = decodeUtf8(content);
        if (text.isEmpty()) {
            return wholeFileProblem("the file is not valid UTF-8");
        }
        String file = text.get();
        if (file.startsWith("﻿")) {
            return wholeFileProblem("the file starts with a byte order mark (BOM); the export has none");
        }
        if (file.isEmpty()) {
            return wholeFileProblem("the file is empty");
        }

        List<String> lines = new ArrayList<>(Arrays.asList(file.split(LINE_END, -1)));
        if (lines.getLast().isEmpty()) {
            lines.removeLast(); // tolerate a final line break, although the export has none
        }
        if (!lines.getFirst().equals(HEADER)) {
            String reason = lines.getFirst().contains("\n")
                    ? "line endings are not CRLF"
                    : "the first line is not the Money Manager header";
            return wholeFileProblem(reason);
        }

        List<SourceRow> rows = new ArrayList<>();
        List<SourceProblem> problems = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            int lineNo = i + 1;
            String raw = lines.get(i);
            List<String> reasons = new ArrayList<>();
            SourceRecord record = parseLine(raw, reasons);
            if (reasons.isEmpty()) {
                rows.add(new SourceRow(lineNo, raw, record));
            } else {
                problems.add(new SourceProblem(lineNo, raw, reasons));
            }
        }
        return new SourceReadResult(rows, problems, lines.size() - 1);
    }

    /** @return the record, or {@code null} with at least one entry added to {@code reasons} */
    private static SourceRecord parseLine(String raw, List<String> reasons) {
        if (raw.indexOf('\r') >= 0 || raw.indexOf('\n') >= 0) {
            reasons.add("contains a line break that is not CRLF");
            return null;
        }
        String[] fields = raw.split(";", -1);
        if (fields.length != FIELDS) {
            // e.g. a ';' inside a note (CSV spec E4): the columns can't be trusted any more
            reasons.add("has " + fields.length + " fields instead of " + FIELDS);
            return null;
        }

        LocalDateTime period = parsePeriod(fields[PERIOD_COL], reasons);
        String account = required(fields[ACCOUNT], "Accounts", reasons);
        String category = required(fields[CATEGORY], "Category", reasons);
        SourceType type = SourceType.fromLabel(fields[TYPE]).orElse(null);
        if (type == null) {
            reasons.add("unknown type in Income/Expense: '" + fields[TYPE] + "'");
        }
        if (!fields[TAG].isEmpty()) {
            // Tags were never used (FR-TX-5 dropped); importing would silently lose this one
            reasons.add("Tag is set, but tags aren't migrated");
        }
        if (!fields[CURRENCY].equals("EUR")) {
            reasons.add("currency is '" + fields[CURRENCY] + "', not EUR (C-7)");
        }
        Money amount = parseAmounts(fields, reasons);

        if (!reasons.isEmpty()) {
            return null;
        }
        return new SourceRecord(
                period,
                account,
                category,
                optional(fields[SUBCATEGORY]),
                optional(fields[NOTE]),
                amount,
                type,
                optional(fields[DESCRIPTION]));
    }

    private static LocalDateTime parsePeriod(String text, List<String> reasons) {
        try {
            return LocalDateTime.parse(text, PERIOD);
        } catch (DateTimeParseException e) {
            reasons.add("Period '" + text + "' is not 'dd.MM.yyyy, HH:mm:ss'");
            return null;
        }
    }

    /**
     * EUR is the amount; Amount and the second Accounts column must round to the same cents (CSV spec §2, parser
     * rule). All three must be clean CSV amounts.
     */
    private static Money parseAmounts(String[] fields, List<String> reasons) {
        Money eur = parseAmount(fields[EUR], "EUR", reasons);
        Money amount = parseAmount(fields[AMOUNT], "Amount", reasons);
        Money accountAmount = parseAmount(fields[ACCOUNT_AMOUNT], "Accounts (amount)", reasons);
        if (eur != null && amount != null && !eur.equals(amount)) {
            reasons.add("EUR and Amount differ after rounding to cents");
        }
        if (eur != null && accountAmount != null && !eur.equals(accountAmount)) {
            reasons.add("EUR and Accounts (amount) differ after rounding to cents");
        }
        return eur;
    }

    private static Money parseAmount(String text, String column, List<String> reasons) {
        try {
            return MoneyFormat.parseCsvAmount(text);
        } catch (IllegalArgumentException e) {
            reasons.add(column + ": " + e.getMessage());
            return null;
        }
    }

    private static String required(String text, String column, List<String> reasons) {
        String value = optional(text);
        if (value == null) {
            reasons.add(column + " is empty");
        }
        return value;
    }

    private static String optional(String text) {
        String value = Normalizer.normalize(text, Normalizer.Form.NFC).strip();
        return value.isEmpty() ? null : value;
    }

    /** Strict decoding: invalid bytes are an error, not silently replaced with U+FFFD. */
    private static Optional<String> decodeUtf8(byte[] content) {
        try {
            return Optional.of(StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString());
        } catch (CharacterCodingException e) {
            return Optional.empty();
        }
    }

    private static SourceReadResult wholeFileProblem(String reason) {
        return new SourceReadResult(
                List.of(), List.of(new SourceProblem(SourceProblem.WHOLE_FILE, null, List.of(reason))), 0);
    }
}
