package financeflow.migration.web;

import financeflow.migration.AccountPreview;
import financeflow.migration.ImportBatch;
import financeflow.migration.MigrationService;
import financeflow.migration.Preview;
import generated.financeflow.api.ImportApi;
import generated.financeflow.api.model.ImportAccountPreview;
import generated.financeflow.api.model.ImportBatchState;
import generated.financeflow.api.model.ImportPreview;
import generated.financeflow.api.model.ImportProblem;
import java.io.IOException;
import java.io.UncheckedIOException;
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

/** The one-time migration as an import batch (WP-26, ADR-0008): upload → preview → commit or discard. */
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
            return toApi(migration.analyze(export.getBytes(), file.getBytes()));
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
                p.unmappedYaml());
        return new generated.financeflow.api.model.ImportBatch(
                        batch.id(), ImportBatchState.fromValue(lower(batch.state())), preview)
                .failure(batch.failure());
    }

    private static ImportAccountPreview toApi(AccountPreview a) {
        return new ImportAccountPreview(a.name(), a.balance().cents())
                .closedOn(a.closedOn())
                .balanceAtClose(
                        a.balanceAtClose() == null ? null : a.balanceAtClose().cents());
    }

    private static ImportProblem toApi(financeflow.migration.domain.ImportProblem p) {
        return new ImportProblem(ImportProblem.TypeEnum.fromValue(lower(p.type())), p.message()).lineNo(p.lineNo());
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
