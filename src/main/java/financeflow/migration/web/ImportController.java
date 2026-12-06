package financeflow.migration.web;

import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountScope;
import financeflow.migration.AccountPreview;
import financeflow.migration.ImportBatch;
import financeflow.migration.MappingChoice;
import financeflow.migration.MigrationService;
import financeflow.migration.Preview;
import financeflow.migration.domain.ImportRun;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceType;
import generated.financeflow.api.ImportApi;
import generated.financeflow.api.model.ImportAccountChoice;
import generated.financeflow.api.model.ImportAccountPreview;
import generated.financeflow.api.model.ImportBatchState;
import generated.financeflow.api.model.ImportCategoryChoice;
import generated.financeflow.api.model.ImportChosenMapping;
import generated.financeflow.api.model.ImportMappingChoices;
import generated.financeflow.api.model.ImportPeriod;
import generated.financeflow.api.model.ImportPreview;
import generated.financeflow.api.model.ImportProblem;
import generated.financeflow.api.model.ImportReplaced;
import generated.financeflow.api.model.ImportReplacedBooking;
import generated.financeflow.api.model.ImportSourceKey;
import generated.financeflow.api.model.ImportUnmappedAccount;
import generated.financeflow.api.model.ImportUnmappedCategory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The Money Manager import as an import batch (WP-26, ADR-0008, ADR-0013): upload → mappings → preview → commit. */
@RestController
@RequestMapping("/api")
class ImportController implements ImportApi {

    private final MigrationService migration;

    ImportController(MigrationService migration) {
        this.migration = migration;
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.ImportBatch analyzeImport(MultipartFile export, MultipartFile file) {
        try {
            byte[] migrationFile = file == null || file.isEmpty() ? null : file.getBytes();
            return toApi(migration.analyze(export.getBytes(), export.getOriginalFilename(), migrationFile));
        } catch (IllegalStateException e) {
            throw problem(
                    HttpStatus.CONFLICT,
                    "IMPORT_IN_PROGRESS",
                    "Gerade wird ein Import geschrieben. Bitte warten, bis er fertig ist.",
                    e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public generated.financeflow.api.model.ImportBatch getCurrentImportBatch() {
        return migration.current().map(ImportController::toApi).orElseThrow(ImportController::notFound);
    }

    @Override
    public generated.financeflow.api.model.ImportBatch getImportBatch(UUID batchId) {
        return migration
                .current()
                .filter(b -> b.id().equals(batchId))
                .map(ImportController::toApi)
                .orElseThrow(ImportController::notFound);
    }

    @Override
    public generated.financeflow.api.model.ImportBatch commitImport(UUID batchId) {
        try {
            return toApi(migration.commit(batchId));
        } catch (NoSuchElementException e) {
            throw notFound();
        } catch (IllegalStateException e) {
            throw problem(
                    HttpStatus.CONFLICT,
                    "IMPORT_BATCH_STATE",
                    "Dieser Import kann nicht bestätigt werden: Er hat Probleme oder wurde verworfen.",
                    e);
        }
    }

    @Override
    public generated.financeflow.api.model.ImportBatch chooseImportMappings(
            UUID batchId, ImportMappingChoices choices) {
        List<MappingChoice> domain = new ArrayList<>();
        for (ImportAccountChoice a : choices.getAccounts()) {
            if ((a.getAccountId() == null) == (a.getNewAccount() == null)) {
                throw problem(
                        HttpStatus.BAD_REQUEST,
                        "IMPORT_MAPPING",
                        "Pro Kontoname entweder ein bestehendes oder ein neues Konto wählen.",
                        null);
            }
            if (a.getAccountId() != null) {
                domain.add(new MappingChoice.ToAccount(a.getSourceName(), a.getAccountId()));
            } else {
                var n = a.getNewAccount();
                domain.add(new MappingChoice.NewAccount(
                        a.getSourceName(),
                        n.getName(),
                        AccountKind.valueOf(upper(n.getKind().getValue())),
                        AccountScope.valueOf(upper(n.getScope().getValue())),
                        n.getParentId()));
            }
        }
        for (ImportCategoryChoice c : choices.getCategories()) {
            domain.add(new MappingChoice.ToCategory(toDomain(c.getSource()), c.getCategoryId()));
        }
        try {
            return toApi(migration.choose(batchId, domain));
        } catch (NoSuchElementException e) {
            throw notFound();
        } catch (IllegalArgumentException e) {
            throw problem(HttpStatus.BAD_REQUEST, "IMPORT_MAPPING", e.getMessage(), e);
        } catch (IllegalStateException e) {
            throw problem(
                    HttpStatus.CONFLICT,
                    "IMPORT_BATCH_STATE",
                    "Zuordnungen lassen sich nur für einen geprüften, noch nicht ausgeführten Import wählen.",
                    e);
        }
    }

    @Override
    public List<generated.financeflow.api.model.ImportRun> listImportRuns() {
        return migration.runs().stream().map(ImportController::toApi).toList();
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discardImport(UUID batchId) {
        try {
            migration.discard(batchId);
        } catch (NoSuchElementException e) {
            throw notFound();
        }
    }

    private static generated.financeflow.api.model.ImportBatch toApi(ImportBatch batch) {
        Preview p = batch.preview();
        ImportPreview preview = new ImportPreview(
                        p.dataLines(),
                        p.income(),
                        p.expenses(),
                        p.transfers(),
                        p.corrections(),
                        p.ignored(),
                        p.accounts().stream().map(ImportController::toApi).toList(),
                        p.problems().stream().map(ImportController::toApi).toList(),
                        p.unmappedYaml(),
                        p.firstImport(),
                        p.unmappedAccounts().stream()
                                .map(u -> new ImportUnmappedAccount(u.sourceName(), u.rows()))
                                .toList(),
                        p.unmappedCategories().stream()
                                .map(u -> new ImportUnmappedCategory(toApi(u.source()), u.rows()))
                                .toList(),
                        p.chosen().stream()
                                .map(c -> new ImportChosenMapping(c.source(), c.target(), c.newAccount()))
                                .toList())
                .period(
                        p.period() == null
                                ? null
                                : new ImportPeriod(
                                        p.period().fileName(),
                                        p.period().from(),
                                        p.period().to(),
                                        p.period().incomplete()))
                .replaced(p.replaced() == null ? null : toApi(p.replaced()));
        return new generated.financeflow.api.model.ImportBatch(
                        batch.id(), ImportBatchState.fromValue(lower(batch.state())), preview)
                .failure(batch.failure());
    }

    private static ImportReplaced toApi(Preview.Replaced r) {
        return new ImportReplaced(
                r.from(),
                r.to(),
                r.imported(),
                r.others().stream()
                        .map(b -> new ImportReplacedBooking(
                                        b.date(),
                                        generated.financeflow.api.model.BookingKind.fromValue(lower(b.kind())),
                                        b.amount().cents(),
                                        b.account())
                                .counterpart(b.counterpart())
                                .note(b.note()))
                        .toList());
    }

    private static generated.financeflow.api.model.ImportRun toApi(ImportRun r) {
        return new generated.financeflow.api.model.ImportRun(
                r.id(),
                r.fileName(),
                r.period().from(),
                r.period().to(),
                r.incomplete(),
                r.firstImport(),
                r.dataLines(),
                r.income() + r.expenses() + r.transfers() + r.corrections(),
                r.ignored(),
                r.replaced(),
                r.importedAt().atOffset(ZoneOffset.UTC),
                r.remainingLines());
    }

    private static ImportSourceKey toApi(SourceKey key) {
        return new ImportSourceKey(ImportSourceKey.TypeEnum.fromValue(key.type().label()), key.category())
                .subcategory(key.subcategory());
    }

    private static SourceKey toDomain(ImportSourceKey key) {
        SourceType type = SourceType.fromLabel(key.getType().getValue()).orElseThrow();
        String sub = key.getSubcategory() == null || key.getSubcategory().isEmpty() ? null : key.getSubcategory();
        return new SourceKey(type, key.getCategory(), sub);
    }

    private static ImportAccountPreview toApi(AccountPreview a) {
        return new ImportAccountPreview(a.name(), a.balance().cents(), a.created())
                .closedOn(a.closedOn())
                .balanceAtClose(
                        a.balanceAtClose() == null ? null : a.balanceAtClose().cents());
    }

    private static ImportProblem toApi(financeflow.migration.domain.ImportProblem p) {
        return new ImportProblem(ImportProblem.TypeEnum.fromValue(lower(p.type())), p.message()).lineNo(p.lineNo());
    }

    private static String upper(String value) {
        return value.toUpperCase(Locale.ROOT);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static ErrorResponseException notFound() {
        return problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Diesen Import gibt es nicht (mehr).", null);
    }

    private static ErrorResponseException problem(HttpStatus status, String code, String detail, Throwable cause) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return new ErrorResponseException(status, problem, cause);
    }
}
