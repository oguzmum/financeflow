package financeflow.migration.web;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * {@code /import/batches} (WP-26/27, ADR-0008) with the fixtures. The fixture's closed account doesn't end at 0, so
 * the "ready" case appends one balancing line (as in {@code MigrationServiceIT}).
 */
class ImportApiIT extends ApiTestSupport {

    private static final String FEBRUARY = "CASHBOOK_2025-02-01~2025-02-28.csv";

    private static final String BALANCING_LINE =
            "\r\n01.02.2025, 08:00:00;Altes Girokonto;Sonstige;;;80,98;Income;;;80,98;EUR;80,98";

    private byte[] csv;
    private byte[] balancedCsv;
    private byte[] yaml;

    @BeforeEach
    void readFixtures() throws Exception {
        String fixture = Files.readString(Path.of("docs/import/fixtures/money-manager-sample.csv"));
        csv = fixture.getBytes(StandardCharsets.UTF_8);
        balancedCsv = (fixture + BALANCING_LINE).getBytes(StandardCharsets.UTF_8);
        yaml = Files.readAllBytes(Path.of("docs/import/fixtures/migration-sample.yaml"));
    }

    @Test
    void uploadAnalyzesAndCommitWrites() throws Exception {
        String id = batchId(upload(balancedCsv, yaml)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("ready"))
                .andExpect(jsonPath("$.failure").doesNotExist())
                .andExpect(jsonPath("$.preview.dataLines").value(31))
                .andExpect(jsonPath("$.preview.transfers").value(3))
                .andExpect(jsonPath("$.preview.problems").isEmpty())
                .andExpect(jsonPath("$.preview.unmappedYaml").value(""))
                .andExpect(jsonPath("$.preview.accounts[?(@.name == 'Altes Girokonto')].closedOn")
                        .value("2025-02-28")));
        get("/api/accounts").andExpect(jsonPath("$").isEmpty()); // the preview wrote nothing

        get("/api/import/batches/current").andExpect(jsonPath("$.id").value(id));
        get("/api/import/batches/" + id).andExpect(jsonPath("$.state").value("ready"));

        post("/api/import/batches/" + id + "/commit", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("committed"));
        // double click: the same result, nothing written twice
        post("/api/import/batches/" + id + "/commit", "")
                .andExpect(jsonPath("$.state").value("committed"));
        get("/api/bookings?limit=500").andExpect(jsonPath("$.items.length()").value(28));
    }

    @Test
    void problemsBlockTheBatch() throws Exception {
        String id = batchId(upload(csv, yaml)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("blocked"))
                .andExpect(jsonPath("$.preview.problems[0].type").value("ledger_rule")));

        assertProblem(post("/api/import/batches/" + id + "/commit", ""), 409, "IMPORT_BATCH_STATE");
    }

    @Test
    void unmappedProblemsCarryLineNumbersAndYaml() throws Exception {
        String brokenYaml =
                new String(yaml, StandardCharsets.UTF_8).replace("source_names: [Bargeld]", "source_names: [Kasse]");

        upload(balancedCsv, brokenYaml.getBytes(StandardCharsets.UTF_8))
                .andExpect(jsonPath("$.state").value("blocked"))
                .andExpect(jsonPath("$.preview.problems[0].type").value("unmapped_account"))
                .andExpect(jsonPath("$.preview.unmappedYaml").value(org.hamcrest.Matchers.containsString("Bargeld")));
    }

    @Test
    void discardThrowsTheBatchAway() throws Exception {
        String id = batchId(upload(balancedCsv, yaml));

        delete("/api/import/batches/" + id).andExpect(status().isNoContent());
        get("/api/import/batches/" + id).andExpect(jsonPath("$.state").value("discarded"));
        assertProblem(post("/api/import/batches/" + id + "/commit", ""), 409, "IMPORT_BATCH_STATE");
    }

    @Test
    void unknownBatchIs404() throws Exception {
        String unknown = UUID.randomUUID().toString();
        assertProblem(get("/api/import/batches/" + unknown), 404, "NOT_FOUND");
        assertProblem(post("/api/import/batches/" + unknown + "/commit", ""), 404, "NOT_FOUND");
        assertProblem(delete("/api/import/batches/" + unknown), 404, "NOT_FOUND");
        assertProblem(get("/api/import/batches/not-a-uuid"), 400, "VALIDATION");
    }

    @Test
    void firstImportWithoutTheMigrationFileIsBlocked() throws Exception {
        mvc.perform(MockMvcRequestBuilders.multipart("/api/import/batches")
                        .file(new MockMultipartFile("export", FEBRUARY, "text/csv", csv)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("blocked"))
                .andExpect(jsonPath("$.preview.firstImport").value(false))
                .andExpect(jsonPath("$.preview.problems[0].type").value("file"));
    }

    @Test
    void laterImportMapsInTheWizardAndListsTheRuns() throws Exception {
        post("/api/import/batches/" + batchId(upload(balancedCsv, yaml)) + "/commit", "");
        byte[] march = ("Period;Accounts;Category;Subcategory;Note;EUR;Income/Expense;Tag;Description;Amount;Currency;"
                        + "Accounts\r\n"
                        + "03.03.2025, 10:00:00;Kreditkarte;Lebensmittel;Supermarkt;;20;Exp.;;;20;EUR;20")
                .getBytes(StandardCharsets.UTF_8);

        String id = batchId(mvc.perform(MockMvcRequestBuilders.multipart("/api/import/batches")
                        .file(new MockMultipartFile("export", "CASHBOOK_2025-03-01~2025-03-31.csv", "text/csv", march)))
                .andExpect(jsonPath("$.state").value("blocked"))
                .andExpect(jsonPath("$.preview.period.from").value("2025-03-01"))
                .andExpect(jsonPath("$.preview.period.incomplete").value(false))
                .andExpect(jsonPath("$.preview.unmappedAccounts[0].sourceName").value("Kreditkarte"))
                .andExpect(jsonPath("$.preview.unmappedAccounts[0].rows").value(1)));

        post("/api/import/batches/" + id + "/mappings", """
                        {"accounts": [{"sourceName": "Kreditkarte",
                                       "newAccount": {"name": "Kreditkarte", "kind": "checking", "scope": "private"}}],
                         "categories": []}
                        """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.state").value("ready"))
                .andExpect(jsonPath("$.preview.chosen[0].newAccount").value(true))
                .andExpect(jsonPath("$.preview.accounts[?(@.name == 'Kreditkarte')].created")
                        .value(true))
                .andExpect(jsonPath("$.preview.replaced.imported").value(0));
        assertProblem(
                post(
                        "/api/import/batches/" + id + "/mappings",
                        "{\"accounts\": [{\"sourceName\": \"X\"}], \"categories\": []}"),
                400,
                "IMPORT_MAPPING");

        post("/api/import/batches/" + id + "/commit", "")
                .andExpect(jsonPath("$.state").value("committed"));
        get("/api/import/runs")
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].fileName").value("CASHBOOK_2025-03-01~2025-03-31.csv"))
                .andExpect(jsonPath("$[0].bookings").value(1))
                .andExpect(jsonPath("$[1].firstImport").value(true))
                .andExpect(jsonPath("$[1].remainingLines").value(31));
    }

    private ResultActions upload(byte[] export, byte[] migrationFile) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.multipart("/api/import/batches")
                .file(new MockMultipartFile("export", FEBRUARY, "text/csv", export))
                .file(new MockMultipartFile("migrationFile", "migration.yaml", "application/yaml", migrationFile)));
    }

    private static String batchId(ResultActions result) throws Exception {
        return com.jayway.jsonpath.JsonPath.read(body(result), "$.id");
    }
}
