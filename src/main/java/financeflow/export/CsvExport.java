package financeflow.export;

import financeflow.export.DataExport.AccountRow;
import financeflow.export.DataExport.BookingRow;
import financeflow.export.DataExport.CategoryRow;
import financeflow.export.DataExport.HoldingPositionRow;
import financeflow.export.DataExport.HoldingValuationLineRow;
import financeflow.export.DataExport.HoldingValuationRow;
import financeflow.export.DataExport.SavingsPlanEtfRow;
import financeflow.export.DataExport.Snapshot;
import financeflow.export.DataExport.WishItemRow;
import financeflow.export.DataExport.WishlistSettingsRow;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The export as CSV files for German Excel (FR-X-4), zipped: UTF-8 with BOM (so Excel detects the encoding), {@code ;}
 * as separator, CRLF, amounts in euros with a decimal comma and no thousands separator, dates {@code TT.MM.JJJJ},
 * timestamps ISO 8601. Columns and their order are part of the format (docs/export/export-format.md).
 */
public final class CsvExport {

    static final String ACCOUNTS = "accounts.csv";
    static final String CATEGORIES = "categories.csv";
    static final String BOOKINGS = "bookings.csv";
    static final String WISH_ITEMS = "wish_items.csv";
    static final String WISHLIST_SETTINGS = "wishlist_settings.csv";
    static final String SAVINGS_PLAN_ETFS = "savings_plan_etfs.csv";
    static final String HOLDING_POSITIONS = "holding_positions.csv";
    static final String HOLDING_VALUATIONS = "holding_valuations.csv";
    static final String HOLDING_VALUATION_LINES = "holding_valuation_lines.csv";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu");
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private record Column<T>(String name, Function<T, String> value) {}

    private static final List<Column<AccountRow>> ACCOUNT_COLUMNS = List.of(
            new Column<>("id", a -> String.valueOf(a.id())),
            new Column<>("name", AccountRow::name),
            new Column<>("kind", AccountRow::kind),
            new Column<>("scope", AccountRow::scope),
            new Column<>("parentId", a -> number(a.parentId())),
            new Column<>("closedOn", a -> date(a.closedOn())),
            new Column<>("createdAt", a -> timestamp(a.createdAt())),
            new Column<>("updatedAt", a -> timestamp(a.updatedAt())));

    private static final List<Column<CategoryRow>> CATEGORY_COLUMNS = List.of(
            new Column<>("id", c -> String.valueOf(c.id())),
            new Column<>("name", CategoryRow::name),
            new Column<>("kind", CategoryRow::kind),
            new Column<>("parentId", c -> number(c.parentId())),
            new Column<>("costType", c -> text(c.costType())),
            new Column<>("archived", c -> String.valueOf(c.archived())),
            new Column<>("createdAt", c -> timestamp(c.createdAt())),
            new Column<>("updatedAt", c -> timestamp(c.updatedAt())));

    private static final List<Column<BookingRow>> BOOKING_COLUMNS = List.of(
            new Column<>("id", b -> String.valueOf(b.id())),
            new Column<>("kind", BookingRow::kind),
            new Column<>("date", b -> date(b.date())),
            new Column<>("amount", b -> euros(b.amount())),
            new Column<>("accountId", b -> String.valueOf(b.accountId())),
            new Column<>("toAccountId", b -> number(b.toAccountId())),
            new Column<>("categoryId", b -> number(b.categoryId())),
            new Column<>("direction", b -> text(b.direction())),
            new Column<>("note", b -> text(b.note())),
            new Column<>("description", b -> text(b.description())),
            new Column<>("createdAt", b -> timestamp(b.createdAt())),
            new Column<>("updatedAt", b -> timestamp(b.updatedAt())));

    private static final List<Column<WishItemRow>> WISH_ITEM_COLUMNS = List.of(
            new Column<>("id", w -> String.valueOf(w.id())),
            new Column<>("name", WishItemRow::name),
            new Column<>("price", w -> euros(w.price())),
            new Column<>("expectedPrice", w -> w.expectedPrice() == null ? "" : euros(w.expectedPrice())),
            new Column<>("addedOn", w -> date(w.addedOn())),
            new Column<>("reason", w -> text(w.reason())),
            new Column<>("priority", WishItemRow::priority),
            new Column<>("url", w -> text(w.url())),
            new Column<>("note", w -> text(w.note())),
            new Column<>("excludeFromExpenses", w -> String.valueOf(w.excludeFromExpenses())),
            new Column<>("status", WishItemRow::status),
            new Column<>("closedOn", w -> date(w.closedOn())),
            new Column<>("paidPrice", w -> w.paidPrice() == null ? "" : euros(w.paidPrice())),
            new Column<>("dropReason", w -> text(w.dropReason())),
            new Column<>("createdAt", w -> timestamp(w.createdAt())),
            new Column<>("updatedAt", w -> timestamp(w.updatedAt())));

    private static final List<Column<WishlistSettingsRow>> WISHLIST_SETTINGS_COLUMNS = List.of(
            new Column<>("noticeDays", s -> String.valueOf(s.noticeDays())),
            new Column<>("longDays", s -> String.valueOf(s.longDays())),
            new Column<>("plannedCategoryId", s -> number(s.plannedCategoryId())),
            new Column<>("updatedAt", s -> timestamp(s.updatedAt())));

    private static final List<Column<SavingsPlanEtfRow>> SAVINGS_PLAN_ETF_COLUMNS = List.of(
            new Column<>("id", e -> String.valueOf(e.id())),
            new Column<>("name", SavingsPlanEtfRow::name),
            new Column<>("isin", e -> text(e.isin())),
            new Column<>("status", SavingsPlanEtfRow::status),
            new Column<>("targetPermille", e -> String.valueOf(e.targetPermille())),
            new Column<>("position", e -> String.valueOf(e.position())),
            new Column<>("note", e -> text(e.note())),
            new Column<>("createdAt", e -> timestamp(e.createdAt())),
            new Column<>("updatedAt", e -> timestamp(e.updatedAt())));

    private static final List<Column<HoldingPositionRow>> HOLDING_POSITION_COLUMNS = List.of(
            new Column<>("id", p -> String.valueOf(p.id())),
            new Column<>("accountId", p -> String.valueOf(p.accountId())),
            new Column<>("name", HoldingPositionRow::name),
            new Column<>("isin", p -> text(p.isin())),
            new Column<>("savingsPlanEtfId", p -> number(p.savingsPlanEtfId())),
            new Column<>("archived", p -> String.valueOf(p.archived())),
            new Column<>("position", p -> String.valueOf(p.position())),
            new Column<>("createdAt", p -> timestamp(p.createdAt())),
            new Column<>("updatedAt", p -> timestamp(p.updatedAt())));

    private static final List<Column<HoldingValuationRow>> HOLDING_VALUATION_COLUMNS = List.of(
            new Column<>("id", v -> String.valueOf(v.id())),
            new Column<>("accountId", v -> String.valueOf(v.accountId())),
            new Column<>("date", v -> date(v.date())),
            new Column<>("cash", v -> euros(v.cash())),
            new Column<>("note", v -> text(v.note())),
            new Column<>("createdAt", v -> timestamp(v.createdAt())),
            new Column<>("updatedAt", v -> timestamp(v.updatedAt())));

    private static final List<Column<HoldingValuationLineRow>> HOLDING_VALUATION_LINE_COLUMNS = List.of(
            new Column<>("valuationId", l -> String.valueOf(l.valuationId())),
            new Column<>("positionId", l -> String.valueOf(l.positionId())),
            new Column<>("value", l -> euros(l.value())),
            new Column<>(
                    "units",
                    l -> l.units() == null ? "" : l.units().toPlainString().replace('.', ',')));

    private CsvExport() {}

    /** The nine files in one ZIP. */
    public static byte[] zip(Snapshot snapshot) {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            entry(zip, ACCOUNTS, table(ACCOUNT_COLUMNS, snapshot.accounts()));
            entry(zip, CATEGORIES, table(CATEGORY_COLUMNS, snapshot.categories()));
            entry(zip, BOOKINGS, table(BOOKING_COLUMNS, snapshot.bookings()));
            entry(zip, WISH_ITEMS, table(WISH_ITEM_COLUMNS, snapshot.wishItems()));
            entry(zip, WISHLIST_SETTINGS, table(WISHLIST_SETTINGS_COLUMNS, List.of(snapshot.wishlistSettings())));
            entry(zip, SAVINGS_PLAN_ETFS, table(SAVINGS_PLAN_ETF_COLUMNS, snapshot.savingsPlanEtfs()));
            entry(zip, HOLDING_POSITIONS, table(HOLDING_POSITION_COLUMNS, snapshot.holdingPositions()));
            entry(zip, HOLDING_VALUATIONS, table(HOLDING_VALUATION_COLUMNS, snapshot.holdingValuations()));
            entry(
                    zip,
                    HOLDING_VALUATION_LINES,
                    table(HOLDING_VALUATION_LINE_COLUMNS, snapshot.holdingValuationLines()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(BOM);
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    static <T> String table(List<Column<T>> columns, List<T> rows) {
        var out = new StringBuilder();
        line(out, columns.stream().map(Column::name).toList());
        for (T row : rows) {
            line(out, columns.stream().map(c -> c.value().apply(row)).toList());
        }
        return out.toString();
    }

    private static void line(StringBuilder out, List<String> values) {
        out.append(String.join(";", values.stream().map(CsvExport::field).toList()))
                .append("\r\n");
    }

    /** RFC 4180 quoting with {@code ;}: quote a field holding a separator, quote, line break or edge spaces. */
    static String field(String value) {
        boolean quote = value.chars().anyMatch(ch -> ch == ';' || ch == '"' || ch == '\n' || ch == '\r')
                || !value.equals(value.strip());
        return quote ? '"' + value.replace("\"", "\"\"") + '"' : value;
    }

    /** {@code 123456} → {@code 1234,56}, {@code -500} → {@code -5,00} (a depot's cash may be negative). */
    static String euros(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString().replace('.', ',');
    }

    private static String date(LocalDate value) {
        return value == null ? "" : DATE.format(value);
    }

    private static String timestamp(OffsetDateTime value) {
        return value.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private static String number(Long value) {
        return value == null ? "" : value.toString();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    /** The column names of each file, in order (docs and tests). */
    static List<String> header(String file) {
        List<? extends Column<?>> columns = switch (file) {
            case ACCOUNTS -> ACCOUNT_COLUMNS;
            case CATEGORIES -> CATEGORY_COLUMNS;
            case BOOKINGS -> BOOKING_COLUMNS;
            case WISH_ITEMS -> WISH_ITEM_COLUMNS;
            case WISHLIST_SETTINGS -> WISHLIST_SETTINGS_COLUMNS;
            case SAVINGS_PLAN_ETFS -> SAVINGS_PLAN_ETF_COLUMNS;
            case HOLDING_POSITIONS -> HOLDING_POSITION_COLUMNS;
            case HOLDING_VALUATIONS -> HOLDING_VALUATION_COLUMNS;
            case HOLDING_VALUATION_LINES -> HOLDING_VALUATION_LINE_COLUMNS;
            default -> throw new IllegalArgumentException(file);
        };
        return columns.stream().map(Column::name).toList();
    }
}
