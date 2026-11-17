package financeflow.export.web;

import financeflow.export.CsvExport;
import financeflow.export.DataExport;
import financeflow.export.DataExport.AccountRow;
import financeflow.export.DataExport.BookingRow;
import financeflow.export.DataExport.CategoryRow;
import generated.financeflow.api.ExportApi;
import generated.financeflow.api.model.AccountKind;
import generated.financeflow.api.model.BookingKind;
import generated.financeflow.api.model.CategoryKind;
import generated.financeflow.api.model.CorrectionDirection;
import generated.financeflow.api.model.CostType;
import generated.financeflow.api.model.Export;
import generated.financeflow.api.model.ExportAccount;
import generated.financeflow.api.model.ExportBooking;
import generated.financeflow.api.model.ExportCategory;
import generated.financeflow.api.model.Scope;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Full data export (WP-38, FR-X-4): the snapshot mapped onto the contract, or zipped as CSV. */
@RestController
@RequestMapping("/api")
class ExportController implements ExportApi {

    private final DataExport export;

    ExportController(DataExport export) {
        this.export = export;
    }

    @Override
    public Export exportJson() {
        DataExport.Snapshot s = export.snapshot();
        return new Export(
                s.formatVersion(),
                s.exportedAt(),
                s.accounts().stream().map(ExportController::account).toList(),
                s.categories().stream().map(ExportController::category).toList(),
                s.bookings().stream().map(ExportController::booking).toList());
    }

    @Override
    public Resource exportCsv() {
        return new ByteArrayResource(CsvExport.zip(export.snapshot()));
    }

    private static ExportAccount account(AccountRow a) {
        return new ExportAccount(
                        a.id(),
                        a.name(),
                        AccountKind.fromValue(a.kind()),
                        Scope.fromValue(a.scope()),
                        a.createdAt(),
                        a.updatedAt())
                .parentId(a.parentId())
                .closedOn(a.closedOn());
    }

    private static ExportCategory category(CategoryRow c) {
        return new ExportCategory(
                        c.id(), c.name(), CategoryKind.fromValue(c.kind()), c.archived(), c.createdAt(), c.updatedAt())
                .parentId(c.parentId())
                .costType(c.costType() == null ? null : CostType.fromValue(c.costType()));
    }

    private static ExportBooking booking(BookingRow b) {
        return new ExportBooking(
                        b.id(),
                        BookingKind.fromValue(b.kind()),
                        b.date(),
                        b.amount(),
                        b.accountId(),
                        b.createdAt(),
                        b.updatedAt())
                .toAccountId(b.toAccountId())
                .categoryId(b.categoryId())
                .direction(b.direction() == null ? null : CorrectionDirection.fromValue(b.direction()))
                .note(b.note())
                .description(b.description());
    }
}
