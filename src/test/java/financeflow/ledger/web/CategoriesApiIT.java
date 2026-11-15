package financeflow.ledger.web;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code /categories} (WP-26/27): both trees, create, rename, cost type, archive, delete. */
class CategoriesApiIT extends ApiTestSupport {

    private long wohnen;
    private long miete;
    private long essen;
    private long gehalt;

    @BeforeEach
    void seed() throws Exception {
        wohnen = expenseCategory("Wohnen", "fixed");
        miete = subcategory("Miete", "expense", wohnen);
        subcategory("Strom", "expense", wohnen);
        essen = expenseCategory("Essen", "variable");
        gehalt = incomeCategory("Gehalt");
    }

    @Test
    void listReturnsBothTreesSortedWithSubcategories() throws Exception {
        get("/api/categories")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expense[*].name").value(contains("Essen", "Wohnen")))
                .andExpect(jsonPath("$.expense[1].costType").value("fixed"))
                .andExpect(jsonPath("$.expense[1].subcategories[*].name").value(contains("Miete", "Strom")))
                .andExpect(jsonPath("$.expense[1].subcategories[0].parentId").value(wohnen))
                .andExpect(jsonPath("$.expense[1].subcategories[0].costType").doesNotExist())
                .andExpect(jsonPath("$.income[0].name").value("Gehalt"))
                .andExpect(jsonPath("$.income[0].costType").doesNotExist())
                .andExpect(jsonPath("$.income[0].subcategories").isEmpty());
    }

    @Test
    void createReturns201() throws Exception {
        post("/api/categories", """
                {"name": "Café", "kind": "expense", "parentId": %d}""".formatted(essen))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Café"))
                .andExpect(jsonPath("$.kind").value("expense"))
                .andExpect(jsonPath("$.parentId").value(essen))
                .andExpect(jsonPath("$.archived").value(false));
    }

    @Test
    void costTypeRulesAre422() throws Exception {
        // FR-CAT-2: exactly on expense main categories
        assertProblem(post("/api/categories", """
                {"name": "Freizeit", "kind": "expense"}"""), 422, "CATEGORY_INVALID");
        assertProblem(post("/api/categories", """
                {"name": "Bonus", "kind": "income", "costType": "fixed"}"""), 422, "CATEGORY_INVALID");
        assertProblem(post("/api/categories", """
                {"name": "Gas", "kind": "expense", "parentId": %d, "costType": "fixed"}""".formatted(wohnen)), 422, "CATEGORY_INVALID");
        assertProblem(patch("/api/categories/" + gehalt, """
                {"costType": "fixed"}"""), 422, "CATEGORY_INVALID");
    }

    @Test
    void treeRulesAre422() throws Exception {
        // one level only; a subcategory has its parent's kind (FR-CAT-4); unique among siblings
        assertProblem(post("/api/categories", """
                {"name": "Nebenkosten", "kind": "expense", "parentId": %d}""".formatted(miete)), 422, "CATEGORY_INVALID");
        assertProblem(post("/api/categories", """
                {"name": "Bonus", "kind": "income", "parentId": %d}""".formatted(wohnen)), 422, "CATEGORY_INVALID");
        assertProblem(post("/api/categories", """
                {"name": "miete", "kind": "expense", "parentId": %d}""".formatted(wohnen)), 422, "CATEGORY_INVALID");
        // the same name under another parent is fine
        post("/api/categories", """
                {"name": "Miete", "kind": "expense", "parentId": %d}""".formatted(essen)).andExpect(status().isCreated());
    }

    @Test
    void slashInNameIs400() throws Exception {
        assertProblem(post("/api/categories", """
                {"name": "Verträge/Abos", "kind": "expense", "costType": "fixed"}"""), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("name")));
    }

    @Test
    void patchRenamesAndChangesCostType() throws Exception {
        patch("/api/categories/" + wohnen, """
                {"name": "Wohnen & Energie", "costType": "variable"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Wohnen & Energie"))
                .andExpect(jsonPath("$.costType").value("variable"))
                .andExpect(jsonPath("$.subcategories[*].name").value(contains("Miete", "Strom")));
    }

    @Test
    void archivingAMainCategoryArchivesItsSubcategories() throws Exception {
        patch("/api/categories/" + wohnen, """
                {"archived": true}""")
                .andExpect(jsonPath("$.archived").value(true))
                .andExpect(jsonPath("$.subcategories[*].archived").value(contains(true, true)));

        patch("/api/categories/" + wohnen, """
                {"archived": false}""")
                .andExpect(jsonPath("$.subcategories[0].archived").value(false));
    }

    @Test
    void unusedCategoryCanBeDeleted() throws Exception {
        delete("/api/categories/" + miete).andExpect(status().isNoContent());
        get("/api/categories")
                .andExpect(jsonPath("$.expense[1].subcategories[*].name").value(contains("Strom")));
    }

    @Test
    void categoryWithBookingsOrSubcategoriesIs409() throws Exception {
        long giro = account("Giro", "checking", "private");
        expense("2026-01-01", 80_000, giro, miete, "Miete");

        assertProblem(delete("/api/categories/" + miete), 409, "CATEGORY_IN_USE");
        assertProblem(delete("/api/categories/" + wohnen), 409, "CATEGORY_IN_USE");
    }

    @Test
    void unknownCategoryIs404() throws Exception {
        assertProblem(patch("/api/categories/999", """
                {"name": "X"}"""), 404, "CATEGORY_NOT_FOUND");
        assertProblem(delete("/api/categories/999"), 404, "CATEGORY_NOT_FOUND");
    }
}
