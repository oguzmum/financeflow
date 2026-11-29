import { useState } from "react";
import { errorMessage } from "../../api/errors";
import { useCategories } from "../../api/queries";
import type { Category, CategoryKind } from "../../api/types";
import {
  Button,
  EmptyState,
  ErrorState,
  Icon,
  LoadingState,
  PageHeader,
  Segmented,
  Sheet,
  Tag,
} from "../../components";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { CreateCategoryForm, EditCategoryForm, type Restructure } from "./CategoryForms";
import { MergePanel, MovePanel, ReassignPanel, SplitAssistant } from "./Restructure";
import {
  CATEGORY_KIND_LABEL,
  COST_TYPE_LABEL,
  type Located,
  findCategory,
  subcategoryCount,
} from "./model";

type Panel =
  | { type: "create"; parentId?: number }
  | { type: "edit"; id: number }
  | { type: Restructure; id: number; targetId?: number };

const RESTRUCTURE_TITLE: Record<Restructure, (name: string) => string> = {
  merge: (name) => `„${name}“ zusammenführen`,
  split: (name) => `„${name}“ aufteilen`,
  move: (name) => `„${name}“ verschieben`,
  reassign: (name) => `Buchungen von „${name}“ umbuchen`,
};

const KINDS: readonly CategoryKind[] = ["expense", "income"];

/**
 * Category management (WP-18, FR-X-3, FR-CAT-*): the expense or income tree with cost types and archived entries;
 * create, rename, cost type, archive and delete in a side panel (sheet on narrow screens).
 */
export function CategoriesPage() {
  const categories = useCategories();
  const [kind, setKind] = useState<CategoryKind>("expense");
  const [panel, setPanel] = useState<Panel>();
  const [status, setStatus] = useState<string>();
  const [collapsed, setCollapsed] = useState<ReadonlySet<number>>(new Set());
  const wide = useMediaQuery("(min-width: 1200px)");

  const trees = categories.data;
  const mains = trees ? (kind === "income" ? trees.income : trees.expense) : [];
  const located: Located | undefined =
    trees && panel && panel.type !== "create" ? findCategory(trees, panel.id) : undefined;
  const parent =
    trees && panel?.type === "create" && panel.parentId !== undefined
      ? findCategory(trees, panel.parentId)?.category
      : undefined;

  const open = (next: Panel) => {
    setPanel(next);
    setStatus(undefined);
  };
  const done = (message?: string) => {
    setPanel(undefined);
    if (message) setStatus(message);
  };
  const toggle = (id: number) =>
    setCollapsed((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });

  const title =
    panel?.type === "create"
      ? parent
        ? "Unterkategorie anlegen"
        : "Hauptkategorie anlegen"
      : panel && panel.type !== "edit" && located
        ? RESTRUCTURE_TITLE[panel.type](located.category.name)
        : (located?.category.name ?? "");
  const context =
    panel?.type === "create"
      ? parent
        ? `Unterkategorie von „${parent.name}“`
        : CATEGORY_KIND_LABEL[kind]
      : located &&
        [
          located.main ? `Unterkategorie von „${located.main.name}“` : "Hauptkategorie",
          located.category.kind === "income" ? "Einnahme" : "Ausgabe",
          located.category.archived && "archiviert",
        ]
          .filter(Boolean)
          .join(" · ");

  const content =
    panel?.type === "create" ? (
      <CreateCategoryForm
        key={`new-${kind}-${panel.parentId ?? ""}`}
        kind={kind}
        parent={parent}
        onDone={done}
      />
    ) : located && trees && panel?.type === "merge" ? (
      <MergePanel
        key={`merge-${located.category.id}-${panel.targetId ?? ""}`}
        located={located}
        trees={trees}
        initialTargetId={panel.targetId}
        onDone={done}
      />
    ) : located && trees && panel?.type === "move" ? (
      <MovePanel
        key={`move-${located.category.id}`}
        located={located}
        trees={trees}
        onDone={done}
        onMergeInstead={(targetId) => open({ type: "merge", id: located.category.id, targetId })}
      />
    ) : located && trees && panel?.type === "split" ? (
      <SplitAssistant
        key={`split-${located.category.id}`}
        located={located}
        trees={trees}
        onDone={done}
      />
    ) : located && trees && panel?.type === "reassign" ? (
      <ReassignPanel
        key={`reassign-${located.category.id}`}
        source={located.category}
        trees={trees}
        onDone={done}
      />
    ) : located ? (
      <EditCategoryForm
        key={located.category.id}
        category={located.category}
        main={located.main}
        onDone={done}
        onRestructure={(type) => open({ type, id: located.category.id })}
      />
    ) : undefined;

  const head = (withTitle: boolean) => (
    <div>
      {context && <div className="text-small ff-muted">{context}</div>}
      {withTitle && <h2 className="ff-card__title">{title}</h2>}
    </div>
  );

  return (
    <>
      <PageHeader
        title="Kategorien"
        context="Zwei Ebenen: Hauptkategorie und Unterkategorie"
        actions={
          <>
            <Segmented
              label="Art"
              className="app-categories__kind"
              options={KINDS.map((value) => ({ value, label: CATEGORY_KIND_LABEL[value] }))}
              value={kind}
              onChange={(value) => {
                setKind(value);
                setPanel(undefined);
              }}
            />
            <Button variant="primary" onClick={() => open({ type: "create" })}>
              Hauptkategorie anlegen
            </Button>
          </>
        }
      />
      {status && (
        <p className="app-status" role="status">
          {status}
        </p>
      )}

      <div className="app-split">
        <div className="app-split__main">
          {categories.isPending ? (
            <LoadingState />
          ) : categories.isError ? (
            <ErrorState title="Kategorien nicht geladen">
              {errorMessage(categories.error)}
            </ErrorState>
          ) : mains.length === 0 ? (
            <EmptyState
              title={`Noch keine Kategorien für ${CATEGORY_KIND_LABEL[kind]}.`}
              action={
                <Button variant="primary" onClick={() => open({ type: "create" })}>
                  Hauptkategorie anlegen
                </Button>
              }
            />
          ) : (
            <>
              <CategoryTree
                kind={kind}
                mains={mains}
                selectedId={panel && panel.type !== "create" ? panel.id : undefined}
                collapsed={collapsed}
                onToggle={toggle}
                onEdit={(id) => open({ type: "edit", id })}
                onAddSub={(parentId) => open({ type: "create", parentId })}
              />
              <p className="text-small ff-muted app-hint">
                Archivierte Kategorien stehen nicht mehr zur Auswahl, ihre Buchungen bleiben in
                allen Auswertungen. Die Unterkategorien einer archivierten Hauptkategorie gelten mit
                als archiviert.
              </p>
            </>
          )}
        </div>

        {wide && content && (
          <aside
            className={[
              "ff-card",
              "app-split__panel",
              panel && panel.type !== "create" && panel.type !== "edit" && "app-split__panel--wide",
            ]
              .filter(Boolean)
              .join(" ")}
            aria-label={title}
          >
            {head(true)}
            {content}
          </aside>
        )}
      </div>

      {!wide && (
        <Sheet open={content !== undefined} onClose={() => setPanel(undefined)} title={title}>
          {head(false)}
          {content}
        </Sheet>
      )}
    </>
  );
}

function CategoryTree({
  kind,
  mains,
  selectedId,
  collapsed,
  onToggle,
  onEdit,
  onAddSub,
}: {
  kind: CategoryKind;
  mains: readonly Category[];
  selectedId?: number;
  collapsed: ReadonlySet<number>;
  onToggle: (id: number) => void;
  onEdit: (id: number) => void;
  onAddSub: (parentId: number) => void;
}) {
  const withCostType = kind === "expense";
  return (
    <div className="app-tree" data-cost-type={withCostType || undefined}>
      <div className="app-tree__row app-tree__row--head" aria-hidden="true">
        <span className="text-label ff-muted">Kategorie</span>
        {withCostType && <span className="text-label ff-muted">Kostenart</span>}
        <span />
      </div>
      <ul className="app-tree__list" aria-label={`Kategorien für ${CATEGORY_KIND_LABEL[kind]}`}>
        {mains.map((main) => {
          const isCollapsed = collapsed.has(main.id);
          const subsId = `subs-${main.id}`;
          return (
            <li key={main.id}>
              <div
                className={[
                  "app-tree__row",
                  "app-tree__row--main",
                  main.archived && "is-archived",
                  main.id === selectedId && "is-selected",
                ]
                  .filter(Boolean)
                  .join(" ")}
              >
                <span className="app-tree__name">
                  {main.subcategories.length > 0 ? (
                    <button
                      type="button"
                      className="app-tree__toggle"
                      aria-expanded={!isCollapsed}
                      aria-controls={subsId}
                      onClick={() => onToggle(main.id)}
                    >
                      <Icon name="chevron" className="app-tree__chevron" />
                      <span className="app-visually-hidden">
                        Unterkategorien von {main.name} {isCollapsed ? "zeigen" : "verbergen"}
                      </span>
                    </button>
                  ) : (
                    <span className="app-tree__toggle-space" />
                  )}
                  <CategoryButton
                    category={main}
                    selected={main.id === selectedId}
                    onEdit={onEdit}
                  />
                  {isCollapsed && (
                    <span className="text-small ff-muted app-tree__count">
                      · {subcategoryCount(main)}
                    </span>
                  )}
                </span>
                {withCostType && (
                  <span className="app-tree__cost">
                    {main.costType && (
                      <>
                        <i
                          className={`app-tree__dot app-tree__dot--${main.costType}`}
                          aria-hidden="true"
                        />
                        {COST_TYPE_LABEL[main.costType]}
                      </>
                    )}
                  </span>
                )}
                <span className="app-tree__actions">
                  {!main.archived && (
                    <button
                      type="button"
                      className="ff-btn ff-btn--ghost"
                      aria-label={`Unterkategorie für ${main.name} anlegen`}
                      onClick={() => onAddSub(main.id)}
                    >
                      + Unterkategorie
                    </button>
                  )}
                </span>
              </div>
              {main.subcategories.length > 0 && !isCollapsed && (
                <ul id={subsId} className="app-tree__list">
                  {main.subcategories.map((sub) => (
                    <li
                      key={sub.id}
                      className={[
                        "app-tree__row",
                        "app-tree__row--sub",
                        sub.archived && "is-archived",
                        sub.id === selectedId && "is-selected",
                      ]
                        .filter(Boolean)
                        .join(" ")}
                    >
                      <span className="app-tree__name">
                        <CategoryButton
                          category={sub}
                          selected={sub.id === selectedId}
                          onEdit={onEdit}
                        />
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}

function CategoryButton({
  category,
  selected,
  onEdit,
}: {
  category: Category;
  selected: boolean;
  onEdit: (id: number) => void;
}) {
  return (
    <>
      <button
        type="button"
        className="app-tree__edit"
        aria-label={`${category.name} bearbeiten`}
        aria-current={selected ? "true" : undefined}
        onClick={() => onEdit(category.id)}
      >
        {category.name}
      </button>
      {category.archived && <Tag>Archiviert</Tag>}
    </>
  );
}
