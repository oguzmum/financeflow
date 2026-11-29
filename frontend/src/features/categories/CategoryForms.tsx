import { useMutation, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";
import { api } from "../../api/client";
import { ApiError, call, errorMessage } from "../../api/errors";
import { invalidateAfterMasterDataChange } from "../../api/queries";
import type {
  Category,
  CategoryCreate,
  CategoryKind,
  CategoryUpdate,
  CostType,
} from "../../api/types";
import { Button, Field, Input, Segmented } from "../../components";
import { NAME_MAX } from "../accounts/model";
import { COST_TYPES, COST_TYPE_LABEL, categoryNameError, hasCostType } from "./model";

type Done = (message?: string) => void;

/** The restructuring operations of WP-45. */
export type Restructure = "merge" | "split" | "move" | "reassign";

function Alert({ message }: { message?: string }) {
  if (!message) return null;
  return (
    <div className="app-alert" role="alert">
      {message}
    </div>
  );
}

function NameField({
  value,
  error,
  onChange,
}: {
  value: string;
  error?: string;
  onChange: (value: string) => void;
}) {
  return (
    <Field label="Name" error={error}>
      {(control) => (
        <Input
          {...control}
          required
          maxLength={NAME_MAX}
          autoComplete="off"
          value={value}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
    </Field>
  );
}

function CostTypeField({
  value,
  onChange,
  help,
}: {
  value: CostType;
  onChange: (value: CostType) => void;
  help: string;
}) {
  return (
    <div className="ff-field">
      <span className="ff-field__label">Kostenart</span>
      <Segmented
        label="Kostenart"
        options={COST_TYPES.map((type) => ({ value: type, label: COST_TYPE_LABEL[type] }))}
        value={value}
        onChange={onChange}
      />
      <span className="ff-field__help">{help}</span>
    </div>
  );
}

const nameFieldError = (failure: unknown) =>
  failure instanceof ApiError ? failure.fieldErrors().name : undefined;

// --- create ----------------------------------------------------------------------------------------------------------

/** Create a main category of `kind`, or a subcategory of `parent` (it takes the parent's kind). */
export function CreateCategoryForm({
  kind,
  parent,
  onDone,
}: {
  kind: CategoryKind;
  parent?: Category;
  onDone: Done;
}) {
  const client = useQueryClient();
  const [name, setName] = useState("");
  const [costType, setCostType] = useState<CostType>("variable");
  const [error, setError] = useState<string>();
  const [message, setMessage] = useState<string>();
  const withCostType = hasCostType(kind, parent === undefined);

  const create = useMutation({
    mutationFn: (body: CategoryCreate) => call<Category>(() => api.POST("/categories", { body })),
    onSuccess: async (category) => {
      await invalidateAfterMasterDataChange(client);
      onDone(`Kategorie „${category.name}“ angelegt.`);
    },
    onError: (failure) => {
      setError(nameFieldError(failure));
      setMessage(errorMessage(failure));
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (create.isPending) return;
    const problem = categoryNameError(name);
    setError(problem);
    setMessage(undefined);
    if (problem) return;
    create.mutate({
      name: name.trim(),
      kind: parent?.kind ?? kind,
      parentId: parent?.id,
      costType: withCostType ? costType : undefined,
    });
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <NameField
        value={name}
        error={error}
        onChange={(value) => {
          setName(value);
          setError(undefined);
        }}
      />
      {withCostType && (
        <CostTypeField
          value={costType}
          onChange={setCostType}
          help="Fixkosten fallen regelmäßig in gleicher Höhe an (Miete, Versicherungen), alles andere ist variabel."
        />
      )}
      {parent && (
        <p className="text-small ff-muted app-hint">
          Unterkategorien haben keine eigene Kostenart, sie zählen wie „{parent.name}“.
        </p>
      )}
      <Alert message={message} />
      <div className="app-form__actions app-form__actions--end">
        <Button disabled={create.isPending} onClick={() => onDone()}>
          Abbrechen
        </Button>
        <Button type="submit" variant="primary" disabled={create.isPending}>
          {create.isPending ? "Speichert …" : "Anlegen"}
        </Button>
      </div>
    </form>
  );
}

// --- edit ------------------------------------------------------------------------------------------------------------

/**
 * Rename, change the cost type, archive or unarchive, delete (ADR-0004 rules 5, 9, 10). Mount with
 * `key={category.id}` so the form resets per category.
 */
export function EditCategoryForm({
  category,
  main,
  onDone,
  onRestructure,
}: {
  category: Category;
  /** The main category, when `category` is a subcategory. */
  main?: Category;
  onDone: Done;
  /** Opens merge, split, move or re-assign (WP-45) for this category. */
  onRestructure?: (operation: Restructure) => void;
}) {
  const client = useQueryClient();
  const [name, setName] = useState(category.name);
  const [costType, setCostType] = useState<CostType>(category.costType ?? "variable");
  const [error, setError] = useState<string>();
  const [message, setMessage] = useState<string>();
  const [confirmDelete, setConfirmDelete] = useState(false);
  const withCostType = hasCostType(category.kind, main === undefined);
  const hasSubs = category.subcategories.length > 0;
  // A subcategory of an archived main category is archived through it and can't come back on its own
  const archivedByMain = main?.archived === true;

  const finish = async (text: string) => {
    await invalidateAfterMasterDataChange(client);
    onDone(text);
  };
  const fail = (failure: unknown) => {
    setError(nameFieldError(failure));
    setMessage(errorMessage(failure));
    setConfirmDelete(false);
  };

  const update = useMutation({
    mutationFn: (body: CategoryUpdate) =>
      call<Category>(() =>
        api.PATCH("/categories/{categoryId}", {
          params: { path: { categoryId: category.id } },
          body,
        }),
      ),
    onSuccess: (updated, body) =>
      finish(
        body.archived === true
          ? `„${updated.name}“ archiviert.`
          : body.archived === false
            ? `„${updated.name}“ ist wieder auswählbar.`
            : `„${updated.name}“ gespeichert.`,
      ),
    onError: fail,
  });
  const remove = useMutation({
    mutationFn: () =>
      call<unknown>(() =>
        api.DELETE("/categories/{categoryId}", { params: { path: { categoryId: category.id } } }),
      ),
    onSuccess: () => finish(`Kategorie „${category.name}“ gelöscht.`),
    onError: fail,
  });
  const busy = update.isPending || remove.isPending;

  function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    const problem = categoryNameError(name);
    setError(problem);
    setMessage(undefined);
    if (problem) return;
    const body: CategoryUpdate = {};
    if (name.trim() !== category.name) body.name = name.trim();
    if (withCostType && costType !== category.costType) body.costType = costType;
    if (Object.keys(body).length === 0) {
      onDone();
      return;
    }
    update.mutate(body);
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <NameField
        value={name}
        error={error}
        onChange={(value) => {
          setName(value);
          setError(undefined);
          setConfirmDelete(false);
        }}
      />
      {withCostType && (
        <CostTypeField
          value={costType}
          onChange={setCostType}
          help="Nur Hauptkategorien für Ausgaben haben eine Kostenart. Eine Änderung gilt für alle Jahre."
        />
      )}
      <p className="text-small ff-muted app-hint">
        Umbenennen ändert keine Summe: Buchungen verweisen auf die Kategorie, nicht auf den Namen.
      </p>
      <Alert message={message} />
      <div className="app-form__actions app-form__actions--end">
        <Button disabled={busy} onClick={() => onDone()}>
          Abbrechen
        </Button>
        <Button type="submit" variant="primary" disabled={busy}>
          {update.isPending ? "Speichert …" : "Speichern"}
        </Button>
      </div>

      <hr className="app-divider" />
      <div className="app-form__actions">
        {category.archived ? (
          <Button
            disabled={busy || archivedByMain}
            onClick={() => update.mutate({ archived: false })}
          >
            Wiederherstellen
          </Button>
        ) : (
          <Button disabled={busy} onClick={() => update.mutate({ archived: true })}>
            Archivieren
          </Button>
        )}
        <Button
          variant="danger"
          disabled={busy || hasSubs}
          onClick={() => (confirmDelete ? remove.mutate() : setConfirmDelete(true))}
        >
          {confirmDelete ? "Wirklich löschen?" : "Löschen"}
        </Button>
      </div>
      <p className="text-small ff-muted app-hint">
        {archivedByMain
          ? `Archiviert über die Hauptkategorie „${main?.name}“. Wiederherstellen geht dort.`
          : hasSubs
            ? "Löschen geht erst ohne Unterkategorien. Archivieren blendet die Kategorie samt Unterkategorien in der Erfassung aus."
            : category.archived
              ? "Archivierte Kategorien stehen nicht zur Auswahl, ihre Buchungen bleiben in allen Auswertungen."
              : "Archivieren blendet die Kategorie in der Erfassung aus. Löschen geht nur ohne Buchungen."}
      </p>

      {onRestructure && (
        <section className="app-restructure" aria-labelledby={`restructure-${category.id}`}>
          <hr className="app-divider" />
          <h3 id={`restructure-${category.id}`} className="text-label ff-muted">
            Umbauen
          </h3>
          <div className="app-restructure__actions">
            <Button disabled={busy} onClick={() => onRestructure("merge")}>
              Zusammenführen …
            </Button>
            <Button disabled={busy} onClick={() => onRestructure("split")}>
              Aufteilen …
            </Button>
            {main && (
              <Button disabled={busy} onClick={() => onRestructure("move")}>
                Verschieben …
              </Button>
            )}
            <Button disabled={busy} onClick={() => onRestructure("reassign")}>
              Buchungen umbuchen …
            </Button>
          </div>
        </section>
      )}
    </form>
  );
}
