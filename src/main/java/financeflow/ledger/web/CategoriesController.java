package financeflow.ledger.web;

import static financeflow.ledger.web.ApiMapping.lower;
import static financeflow.ledger.web.ApiMapping.toDomain;

import financeflow.ledger.CategoryService;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.NewCategory;
import generated.financeflow.api.CategoriesApi;
import generated.financeflow.api.model.Category;
import generated.financeflow.api.model.CategoryCreate;
import generated.financeflow.api.model.CategoryKind;
import generated.financeflow.api.model.CategoryMerge;
import generated.financeflow.api.model.CategoryMove;
import generated.financeflow.api.model.CategoryTrees;
import generated.financeflow.api.model.CategoryUpdate;
import generated.financeflow.api.model.CostType;
import generated.financeflow.api.model.RestructurePreview;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Categories (WP-26): both trees, create, rename, cost type, archive, delete; merge and move (WP-45). */
@RestController
@RequestMapping("/api")
class CategoriesController implements CategoriesApi {

    private static final Collator GERMAN = Collator.getInstance(Locale.GERMAN);
    private static final Comparator<CategoryDetails> BY_NAME = Comparator.comparing(CategoryDetails::name, GERMAN);

    private final CategoryService categories;

    CategoriesController(CategoryService categories) {
        this.categories = categories;
    }

    @Override
    public CategoryTrees listCategories() {
        List<CategoryDetails> all = categories.list();
        List<Category> income = new ArrayList<>();
        List<Category> expense = new ArrayList<>();
        all.stream().filter(CategoryDetails::isMain).sorted(BY_NAME).forEach(main -> {
            Category tree = toApi(main, all);
            (main.kind() == financeflow.ledger.domain.CategoryKind.INCOME ? income : expense).add(tree);
        });
        return new CategoryTrees(income, expense);
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public Category createCategory(CategoryCreate body) {
        long id = categories.create(new NewCategory(
                body.getName().strip(),
                toDomain(body.getKind(), financeflow.ledger.domain.CategoryKind.class),
                body.getParentId(),
                toDomain(body.getCostType(), financeflow.ledger.domain.CostType.class),
                false));
        return view(id);
    }

    @Override
    public Category updateCategory(Long categoryId, CategoryUpdate body) {
        categories.update(
                categoryId,
                body.getName() == null ? null : body.getName().strip(),
                toDomain(body.getCostType(), financeflow.ledger.domain.CostType.class),
                body.getArchived());
        return view(categoryId);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCategory(Long categoryId) {
        categories.delete(categoryId);
    }

    @Override
    public RestructurePreview mergeCategory(Long categoryId, CategoryMerge body) {
        return ApiMapping.toApi(
                categories.merge(categoryId, body.getTargetId(), body.getDryRun(), toDomain(body.getExpected())));
    }

    @Override
    public RestructurePreview moveCategory(Long categoryId, CategoryMove body) {
        return ApiMapping.toApi(
                categories.move(categoryId, body.getParentId(), body.getDryRun(), toDomain(body.getExpected())));
    }

    private Category view(long categoryId) {
        return toApi(categories.get(categoryId), categories.list());
    }

    /** A main category with its subcategories, or a subcategory with the effective archived flag. */
    private static Category toApi(CategoryDetails c, List<CategoryDetails> all) {
        CategoryDetails main = c.isMain()
                ? c
                : all.stream().filter(m -> m.id() == c.parentId()).findFirst().orElseThrow();
        List<Category> subs = c.isMain()
                ? all.stream()
                        .filter(s -> Long.valueOf(c.id()).equals(s.parentId()))
                        .sorted(BY_NAME)
                        .map(s -> toApi(s, all))
                        .toList()
                : List.of();
        return new Category(
                        c.id(),
                        c.name(),
                        CategoryKind.fromValue(lower(c.kind())),
                        c.archived() || main.archived(),
                        subs)
                .parentId(c.parentId())
                .costType(c.costType() == null ? null : CostType.fromValue(lower(c.costType())));
    }
}
