package financeflow.migration.moneymanager;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.migration.domain.SourceProblem;
import financeflow.migration.domain.SourceReadResult;
import financeflow.migration.domain.SourceRecord;
import financeflow.migration.domain.SourceRow;
import financeflow.migration.domain.SourceType;
import financeflow.shared.Money;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyManagerCsvReaderTest {

    private static final Path FIXTURE = Path.of("docs/import/fixtures/money-manager-sample.csv");
    private static final String VALID =
            "28.02.2025, 21:05:10;Girokonto;Restaurant;Abendessen;Pizza;23,5;Exp.;;;23,5;EUR;23,5";

    private final MoneyManagerCsvReader reader = new MoneyManagerCsvReader();

    /** The invented fixture from WP-02, which covers every case the CSV spec describes. */
    @Nested
    class Fixture {

        private final SourceReadResult result = reader.read(fixture());

        @Test
        void everyLineParses() {
            assertThat(result.problems()).isEmpty();
            assertThat(result.dataLines()).isEqualTo(30);
            assertThat(result.rows()).hasSize(30);
        }

        @Test
        void lineNumbersArePhysicalLinesAfterTheHeader() {
            assertThat(result.rows().getFirst().lineNo()).isEqualTo(2);
            assertThat(result.rows().getLast().lineNo()).isEqualTo(31);
        }

        @Test
        void countsPerType() {
            Map<SourceType, Long> counts = result.rows().stream()
                    .collect(Collectors.groupingBy(row -> row.record().type(), Collectors.counting()));
            assertThat(counts)
                    .containsEntry(SourceType.EXPENSE, 17L)
                    .containsEntry(SourceType.INCOME, 5L)
                    .containsEntry(SourceType.TRANSFER_OUT, 3L)
                    .containsEntry(SourceType.TRANSFER_IN, 3L)
                    .containsEntry(SourceType.INCOME_BALANCE, 1L)
                    .containsEntry(SourceType.EXPENSE_BALANCE, 1L);
        }

        @Test
        void fullyTypedRecord() {
            assertThat(line(2))
                    .isEqualTo(new SourceRecord(
                            LocalDateTime.of(2025, 2, 28, 21, 5, 10),
                            "Girokonto",
                            "Restaurant",
                            "Abendessen",
                            "Pizza",
                            Money.ofCents(2350),
                            SourceType.EXPENSE,
                            null));
        }

        @Test
        void emptyOptionalFieldsAreNull() {
            SourceRecord salary = line(3);
            assertThat(salary.note()).isNull();
            assertThat(salary.description()).isNull();
            assertThat(line(7).subcategory()).isNull(); // transfer
        }

        @Test
        void floatArtifactsAreRoundedToCents() {
            assertThat(line(9).amount()).isEqualTo(Money.ofCents(430)); // 4,30000000000001
            assertThat(line(15).amount()).isEqualTo(Money.ofCents(790)); // 7,90000000000009
        }

        @Test
        void fullUtf8IncludingEmojiSurvives() {
            SourceRecord gift = line(16);
            assertThat(gift.note()).isEqualTo("Geschenk 🎁");
            assertThat(gift.description()).isEqualTo("Geschenk für eine Freundin");
            assertThat(line(5).category()).isEqualTo("Abos & Verträge");
        }

        @Test
        void bookingAfterMidnightKeepsItsDate() {
            assertThat(line(15).period()).isEqualTo(LocalDateTime.of(2025, 2, 19, 1, 14, 9));
            assertThat(line(31).period()).isEqualTo(LocalDateTime.of(2025, 2, 1, 0, 0, 1));
        }

        @Test
        void rawLineIsKeptExactly() throws IOException {
            String[] lines = Files.readString(FIXTURE, StandardCharsets.UTF_8).split("\r\n");
            assertThat(result.rows()).allSatisfy(row -> assertThat(row.raw()).isEqualTo(lines[row.lineNo() - 1]));
        }

        @Test
        void twoCoffeesStayTwoRows() {
            // CSV spec Q-7: same day, account, category and amount; both are real (only the time differs)
            assertThat(line(10))
                    .usingRecursiveComparison()
                    .ignoringFields("period")
                    .isEqualTo(line(11));
            assertThat(line(10).period()).isNotEqualTo(line(11).period());
        }

        private SourceRecord line(int lineNo) {
            Map<Integer, SourceRow> byLine =
                    result.rows().stream().collect(Collectors.toMap(SourceRow::lineNo, Function.identity()));
            return byLine.get(lineNo).record();
        }
    }

    @Nested
    class InvalidLines {

        @ParameterizedTest
        @CsvSource(
                delimiter = '|',
                value = {
                    // field count (CSV spec E4: a ';' in a note shifts every column)
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;Abendessen;Pizza; mit; Käse;23,5;Exp.;;;23,5;EUR;23,5 | has 14 fields",
                    "28.02.2025, 21:05:10;Girokonto;Restaurant | has 3 fields",
                    // date
                    "2025-02-28 21:05:10;Girokonto;Restaurant;;;23,5;Exp.;;;23,5;EUR;23,5 | Period",
                    "30.02.2025, 21:05:10;Girokonto;Restaurant;;;23,5;Exp.;;;23,5;EUR;23,5 | Period",
                    "28.02.2025, 21:05;Girokonto;Restaurant;;;23,5;Exp.;;;23,5;EUR;23,5 | Period",
                    // required text
                    "28.02.2025, 21:05:10;;Restaurant;;;23,5;Exp.;;;23,5;EUR;23,5 | Accounts is empty",
                    "28.02.2025, 21:05:10;Girokonto;  ;;;23,5;Exp.;;;23,5;EUR;23,5 | Category is empty",
                    // type
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;23,5;Expense;;;23,5;EUR;23,5 | unknown type",
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;23,5;exp.;;;23,5;EUR;23,5 | unknown type",
                    // amounts (CSV spec Q-3 to Q-5)
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;1.023,5;Exp.;;;1.023,5;EUR;1.023,5 | EUR:",
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;-23,5;Exp.;;;23,5;EUR;23,5 | EUR:",
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;23,505;Exp.;;;23,505;EUR;23,505 | EUR:",
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;23,5;Exp.;;;23,6;EUR;23,5 | EUR and Amount differ",
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;23,5;Exp.;;;23,5;EUR;23,4 | EUR and Accounts (amount) differ",
                    // currency, tag
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;23,5;Exp.;;;23,5;USD;23,5 | currency",
                    "28.02.2025, 21:05:10;Girokonto;Restaurant;;;23,5;Exp.;Urlaub;;23,5;EUR;23,5 | Tag is set",
                })
        void lineBecomesAProblem(String line, String expectedReason) {
            SourceReadResult result = read(fileWith(line));

            assertThat(result.rows()).isEmpty();
            assertThat(result.problems()).singleElement().satisfies(problem -> {
                assertThat(problem.lineNo()).isEqualTo(2);
                assertThat(problem.raw()).isEqualTo(line);
                assertThat(problem.reasons())
                        .anySatisfy(reason -> assertThat(reason).contains(expectedReason));
            });
        }

        @Test
        void allDefectsOfALineAreReported() {
            String line = "xx;;Restaurant;;;abc;Refund;Tag;;23,5;USD;23,5";

            SourceProblem problem = read(fileWith(line)).problems().getFirst();

            assertThat(problem.reasons()).hasSize(6); // period, account, type, tag, currency, EUR
        }

        @Test
        void badLinesDontStopTheRest() {
            SourceReadResult result = read(fileWith(VALID, "broken", VALID, "28.02.2025, 21:05:10;Girokonto"));

            assertThat(result.dataLines()).isEqualTo(4);
            assertThat(result.rows()).extracting(SourceRow::lineNo).containsExactly(2, 4);
            assertThat(result.problems()).extracting(SourceProblem::lineNo).containsExactly(3, 5);
        }

        @Test
        void textIsTrimmedAndNfcNormalized() {
            // "Café" with a combining accent (NFD, as macOS sometimes writes it) and stray spaces
            String line = "28.02.2025, 21:05:10; Bargeld ;Restaurant;Café;;3,8;Exp.;;;3,8;EUR;3,8";

            SourceRecord record = read(fileWith(line)).rows().getFirst().record();

            assertThat(record.account()).isEqualTo("Bargeld");
            assertThat(record.subcategory()).isEqualTo("Café").hasSize(4);
        }
    }

    @Nested
    class WholeFile {

        @Test
        void headerOnlyIsAnEmptyExport() {
            SourceReadResult result = read(MoneyManagerCsvReader.HEADER);

            assertThat(result.hasProblems()).isFalse();
            assertThat(result.dataLines()).isZero();
        }

        @Test
        void trailingLineBreakIsTolerated() {
            SourceReadResult result = read(fileWith(VALID) + "\r\n");

            assertThat(result.hasProblems()).isFalse();
            assertThat(result.rows()).hasSize(1);
        }

        @Test
        void unusableFiles() {
            assertWholeFileProblem(new byte[0], "empty");
            assertWholeFileProblem(utf8("﻿" + fileWith(VALID)), "byte order mark");
            assertWholeFileProblem(utf8(fileWith(VALID).replace("\r\n", "\n")), "not CRLF");
            assertWholeFileProblem(utf8("Datum;Konto\r\n" + VALID), "not the Money Manager header");
            // Latin-1 'ä' (0xE4) is not valid UTF-8
            assertWholeFileProblem(
                    concat(utf8(MoneyManagerCsvReader.HEADER + "\r\n"), new byte[] {(byte) 0xE4}), "not valid UTF-8");
        }

        private void assertWholeFileProblem(byte[] content, String expectedReason) {
            SourceReadResult result = reader.read(content);

            assertThat(result.rows()).isEmpty();
            assertThat(result.problems()).singleElement().satisfies(problem -> {
                assertThat(problem.isWholeFile()).isTrue();
                assertThat(problem.reasons().getFirst()).contains(expectedReason);
            });
        }
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private SourceReadResult read(String content) {
        return reader.read(utf8(content));
    }

    private static String fileWith(String... lines) {
        return MoneyManagerCsvReader.HEADER + "\r\n" + String.join("\r\n", lines);
    }

    private static byte[] fixture() {
        try {
            return Files.readAllBytes(FIXTURE);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] result = new byte[a.length + b.length];
        System.arraycopy(a, 0, result, 0, a.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }
}
