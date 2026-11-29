import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";
import { api } from "../../api/client";
import { ApiError, call, errorMessage } from "../../api/errors";
import { KEYS, invalidateAfterRestructure } from "../../api/queries";
import type {
  Booking,
  BookingPage,
  Category,
  CategoryTrees,
  CostType,
  RestructurePreview,
} from "../../api/types";
import { Amount, Button, Field, Input, Segmented, Select } from "../../components";
import { formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { useDebounced } from "../../lib/useDebounced";
import { COST_TYPES, COST_TYPE_LABEL, type Located } from "./model";
import {
  type PickerGroup,
  REASSIGN_MAX,
  bookingCount,
  confirmed,
  costTypeWarning,
  guardOf,
  mergeDone,
  mergeTargets,
  money,
  moveDone,
  moveTargets,
  nameClash,
  reassignDone,
  reassignTargets,
  selectionSum,
  shiftNote,
  splitNamesError,
} from "./restructuring";

type Done = (message?: string) => void;

function Alert({ message }: { message?: string }) {
  if (!message) return null;
  return (
    <div className="app-alert" role="alert">
      {message}
    </div>
  );
}

// --- shared parts ----------------------------------------------------------------------------------------------------

/** Category picker with one group per main category; the main category itself is the first option. */
function CategoryPicker({
  label,
  groups,
  value,
  onChange,
}: {
  label: string;
  groups: readonly PickerGroup[];
  value: string;
  onChange: (value: string) => void;
}) {
  return (
    <Field label={label}>
      {(control) => (
        <Select {...control} value={value} onChange={(event) => onChange(event.target.value)}>
          <option value="">Bitte wählen …</option>
          {groups.map(({ main, options }) => (
            <optgroup key={main.id} label={main.name}>
              {options.map((option) => (
                <option key={option.id} value={option.id}>
                  {option.id === main.id ? `${main.name} (ohne Unterkategorie)` : option.name}
                </option>
              ))}
            </optgroup>
          ))}
        </Select>
      )}
    </Field>
  );
}

/** What the operation does: bookings, templates, subcategories, cost-type change, shifting totals. */
export function PreviewFacts({
  preview,
  mode,
}: {
  preview: RestructurePreview;
  mode: "merge" | "move" | "reassign";
}) {
  const { bookings } = preview;
  return (
    <div className="app-restructure__preview" aria-label="Vorschau">
      <dl className="app-restructure__facts">
        <div>
          <dt>Buchungen</dt>
          <dd>
            {bookingCount(bookings.count)} · {money(bookings.sum)}
            {bookings.first && bookings.last && (
              <span className="ff-muted">
                {" "}
                · {formatDate(bookings.first)} – {formatDate(bookings.last)}
              </span>
            )}
          </dd>
        </div>
        {mode !== "reassign" && (
          <>
            <div>
              <dt>Daueraufträge</dt>
              <dd>{preview.standingOrders}</dd>
            </div>
            <div>
              <dt>Finanzierungen</dt>
              <dd>{preview.financings}</dd>
            </div>
          </>
        )}
      </dl>
      {preview.subcategories.length > 0 && (
        <ul className="app-restructure__subs" aria-label="Unterkategorien">
          {preview.subcategories.map((sub) => (
            <li key={sub.name}>
              {sub.merged
                ? `„${sub.name}“ wird mit „${sub.targetName}“ zusammengeführt`
                : `„${sub.name}“ zieht mit um`}
            </li>
          ))}
        </ul>
      )}
      {preview.costTypeChange && (
        <p className="app-restructure__warn" role="note">
          {costTypeWarning(preview.costTypeChange)}
        </p>
      )}
      <p className="text-small ff-muted app-hint">{shiftNote(preview)}</p>
    </div>
  );
}

// Not under KEYS.categories: the invalidation after applying must not run the dry run again
const previewKey = (...parts: unknown[]) => ["restructure-preview", ...parts];

// --- merge -----------------------------------------------------------------------------------------------------------

/** Merge (ADR-0004 rule 7): pick the target → preview → confirm by typing the source's name. */
export function MergePanel({
  located,
  trees,
  initialTargetId,
  onDone,
}: {
  located: Located;
  trees: CategoryTrees;
  initialTargetId?: number;
  onDone: Done;
}) {
  const source = located.category;
  const client = useQueryClient();
  const [targetId, setTargetId] = useState(initialTargetId ? String(initialTargetId) : "");
  const [typed, setTyped] = useState("");
  const [message, setMessage] = useState<string>();
  const groups = mergeTargets(trees, source);

  const preview = useQuery({
    queryKey: previewKey("merge", source.id, targetId),
    enabled: targetId !== "",
    gcTime: 0,
    queryFn: () =>
      call<RestructurePreview>(() =>
        api.POST("/categories/{categoryId}/merge", {
          params: { path: { categoryId: source.id } },
          body: { targetId: Number(targetId), dryRun: true },
        }),
      ),
  });

  const merge = useMutation({
    mutationFn: (shown: RestructurePreview) =>
      call<RestructurePreview>(() =>
        api.POST("/categories/{categoryId}/merge", {
          params: { path: { categoryId: source.id } },
          body: { targetId: Number(targetId), dryRun: false, expected: guardOf(shown) },
        }),
      ),
    onSuccess: async (result) => {
      await invalidateAfterRestructure(client);
      onDone(mergeDone(result));
    },
    onError: (failure) => {
      setMessage(errorMessage(failure));
      if (failure instanceof ApiError && failure.code === "CATEGORY_CHANGED")
        void preview.refetch();
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!preview.data || !confirmed(typed, source.name) || merge.isPending) return;
    setMessage(undefined);
    merge.mutate(preview.data);
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <p className="text-small ff-muted app-hint">
        Alle Buchungen, Daueraufträge und Finanzierungen von „{source.name}“ zeigen danach auf das
        Ziel, „{source.name}“ wird gelöscht.
        {source.subcategories.length > 0 &&
          " Die Unterkategorien ziehen mit um; gleichnamige werden zusammengeführt."}
      </p>
      <CategoryPicker
        label="Zusammenführen mit"
        groups={groups}
        value={targetId}
        onChange={(value) => {
          setTargetId(value);
          setTyped("");
          setMessage(undefined);
        }}
      />
      {preview.isError && <Alert message={errorMessage(preview.error)} />}
      {preview.isFetching && !preview.data && <p className="ff-muted">Vorschau lädt …</p>}
      {preview.data && (
        <>
          <PreviewFacts preview={preview.data} mode="merge" />
          <Field label={`Zum Bestätigen „${source.name}“ eintippen`}>
            {(control) => (
              <Input
                {...control}
                autoComplete="off"
                value={typed}
                onChange={(event) => setTyped(event.target.value)}
              />
            )}
          </Field>
        </>
      )}
      <Alert message={message} />
      <div className="app-form__actions app-form__actions--end">
        <Button disabled={merge.isPending} onClick={() => onDone()}>
          Abbrechen
        </Button>
        <Button
          type="submit"
          variant="danger"
          disabled={!preview.data || !confirmed(typed, source.name) || merge.isPending}
        >
          {merge.isPending ? "Führt zusammen …" : "Zusammenführen"}
        </Button>
      </div>
    </form>
  );
}

// --- move ------------------------------------------------------------------------------------------------------------

/** Move a subcategory (ADR-0004 rule 6): pick the new main category → preview → confirm. */
export function MovePanel({
  located,
  trees,
  onDone,
  onMergeInstead,
}: {
  located: Located;
  trees: CategoryTrees;
  onDone: Done;
  /** Name clash: open the merge with the same-name subcategory as the target. */
  onMergeInstead: (targetId: number) => void;
}) {
  const sub = located.category;
  const client = useQueryClient();
  const [parentId, setParentId] = useState("");
  const [message, setMessage] = useState<string>();
  const mains = moveTargets(trees, sub);
  const parent = mains.find((main) => String(main.id) === parentId);
  const twin =
    parent && nameClash(parent, sub.name)
      ? parent.subcategories.find(
          (s) => s.name.trim().toLowerCase() === sub.name.trim().toLowerCase(),
        )
      : undefined;

  const preview = useQuery({
    queryKey: previewKey("move", sub.id, parentId),
    enabled: parent !== undefined && twin === undefined,
    gcTime: 0,
    queryFn: () =>
      call<RestructurePreview>(() =>
        api.POST("/categories/{categoryId}/move", {
          params: { path: { categoryId: sub.id } },
          body: { parentId: Number(parentId), dryRun: true },
        }),
      ),
  });

  const move = useMutation({
    mutationFn: (shown: RestructurePreview) =>
      call<RestructurePreview>(() =>
        api.POST("/categories/{categoryId}/move", {
          params: { path: { categoryId: sub.id } },
          body: { parentId: Number(parentId), dryRun: false, expected: guardOf(shown) },
        }),
      ),
    onSuccess: async (result) => {
      await invalidateAfterRestructure(client);
      onDone(moveDone(result));
    },
    onError: (failure) => {
      setMessage(errorMessage(failure));
      if (failure instanceof ApiError && failure.code === "CATEGORY_CHANGED")
        void preview.refetch();
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!preview.data || move.isPending) return;
    setMessage(undefined);
    move.mutate(preview.data);
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <p className="text-small ff-muted app-hint">
        „{sub.name}“ bekommt eine neue Hauptkategorie, die Buchungen bleiben bei „{sub.name}“.
        Zurückschieben geht jederzeit.
      </p>
      <Field label="Neue Hauptkategorie">
        {(control) => (
          <Select
            {...control}
            value={parentId}
            onChange={(event) => {
              setParentId(event.target.value);
              setMessage(undefined);
            }}
          >
            <option value="">Bitte wählen …</option>
            {mains.map((main) => (
              <option key={main.id} value={main.id}>
                {main.name}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {twin && parent && (
        <div className="app-alert" role="alert">
          Unter „{parent.name}“ gibt es schon „{twin.name}“. Stattdessen zusammenführen?{" "}
          <Button variant="ghost" onClick={() => onMergeInstead(twin.id)}>
            Zusammenführen …
          </Button>
        </div>
      )}
      {preview.isError && <Alert message={errorMessage(preview.error)} />}
      {preview.data && <PreviewFacts preview={preview.data} mode="move" />}
      <Alert message={message} />
      <div className="app-form__actions app-form__actions--end">
        <Button disabled={move.isPending} onClick={() => onDone()}>
          Abbrechen
        </Button>
        <Button type="submit" variant="primary" disabled={!preview.data || move.isPending}>
          {move.isPending ? "Verschiebt …" : "Verschieben"}
        </Button>
      </div>
    </form>
  );
}

// --- re-assign -------------------------------------------------------------------------------------------------------

type Filters = { from: string; to: string; q: string };
const NO_FILTERS: Filters = { from: "", to: "", q: "" };
const PAGE = 500;

/**
 * The source's own bookings (not those of its subcategories), filtered, all pages up to the re-assign limit.
 * `truncated` when there are more.
 */
export function useOwnBookings(categoryId: number, filters: Filters) {
  return useQuery({
    queryKey: [...KEYS.bookings, "own", categoryId, filters],
    queryFn: async () => {
      const items: Booking[] = [];
      let cursor: string | undefined;
      do {
        const page = await call<BookingPage>(() =>
          api.GET("/bookings", {
            params: {
              query: {
                categoryId,
                exactCategory: true,
                from: filters.from || undefined,
                to: filters.to || undefined,
                q: filters.q || undefined,
                limit: PAGE,
                cursor,
              },
            },
          }),
        );
        items.push(...page.items);
        cursor = page.nextCursor;
      } while (cursor && items.length < REASSIGN_MAX);
      return { items: items.slice(0, REASSIGN_MAX), truncated: cursor !== undefined };
    },
  });
}

/**
 * Re-assign bookings (the split tool, also on its own): filter the source's own bookings, tick them (all by default),
 * choose a target, apply. `targets` limits the choice (split step 2); `onApplied` keeps the panel open afterwards.
 */
export function ReassignPanel({
  source,
  trees,
  targets,
  onApplied,
  onDone,
}: {
  source: Category;
  trees: CategoryTrees;
  targets?: readonly Category[];
  onApplied?: (message: string) => void;
  onDone: Done;
}) {
  const client = useQueryClient();
  const [filters, setFilters] = useState<Filters>(NO_FILTERS);
  const [unticked, setUnticked] = useState<ReadonlySet<number>>(new Set());
  const [targetId, setTargetId] = useState(targets?.length === 1 ? String(targets[0]!.id) : "");
  const [preview, setPreview] = useState<RestructurePreview>();
  const [message, setMessage] = useState<string>();
  const q = useDebounced(filters.q.trim());
  const list = useOwnBookings(source.id, { ...filters, q });
  const items = list.data?.items ?? [];
  const ticked = new Set(items.filter((b) => !unticked.has(b.id)).map((b) => b.id));
  const sum = selectionSum(items, ticked);
  const groups: PickerGroup[] = targets
    ? [{ main: { ...source, name: "Neue Kategorien" }, options: [...targets] }]
    : reassignTargets(trees, source);

  const reassign = useMutation({
    mutationFn: (dryRun: boolean) =>
      call<RestructurePreview>(() =>
        api.POST("/bookings/reassign-category", {
          body: { bookingIds: [...ticked], targetCategoryId: Number(targetId), dryRun },
        }),
      ),
    onSuccess: async (result, dryRun) => {
      if (dryRun) {
        setPreview(result);
        return;
      }
      setPreview(undefined);
      setUnticked(new Set());
      await invalidateAfterRestructure(client);
      const text = reassignDone(result);
      if (onApplied) {
        setMessage(undefined);
        onApplied(text);
      } else {
        onDone(text);
      }
    },
    onError: (failure) => setMessage(errorMessage(failure)),
  });

  const change = (patch: Partial<Filters>) => {
    setFilters((current) => ({ ...current, ...patch }));
    setPreview(undefined);
  };
  const toggle = (id: number) => {
    setPreview(undefined);
    setUnticked((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  };
  const canApply = ticked.size > 0 && targetId !== "" && !reassign.isPending;

  return (
    <div className="app-form app-reassign">
      <div className="app-reassign__filters">
        <Field label="Von">
          {(control) => (
            <Input
              {...control}
              type="date"
              value={filters.from}
              onChange={(event) => change({ from: event.target.value })}
            />
          )}
        </Field>
        <Field label="Bis">
          {(control) => (
            <Input
              {...control}
              type="date"
              value={filters.to}
              onChange={(event) => change({ to: event.target.value })}
            />
          )}
        </Field>
        <Field label="Text in Notiz oder Beschreibung" className="app-reassign__q">
          {(control) => (
            <Input
              {...control}
              type="search"
              value={filters.q}
              onChange={(event) => change({ q: event.target.value })}
            />
          )}
        </Field>
      </div>

      <div className="app-reassign__bar">
        <span className="text-body-strong" aria-live="polite">
          {ticked.size} von {items.length} gewählt · <Amount value={sum} kind="transfer" />
        </span>
        <span className="app-form__actions-end">
          <Button variant="ghost" onClick={() => setUnticked(new Set())}>
            alle
          </Button>
          <Button variant="ghost" onClick={() => setUnticked(new Set(items.map((b) => b.id)))}>
            keine
          </Button>
        </span>
      </div>

      {list.isPending ? (
        <p className="ff-muted">Buchungen laden …</p>
      ) : list.isError ? (
        <Alert message={errorMessage(list.error)} />
      ) : items.length === 0 ? (
        <p className="ff-muted">Keine eigenen Buchungen in „{source.name}“ für diese Filter.</p>
      ) : (
        <ul className="app-reassign__list" aria-label="Buchungen zum Umbuchen">
          {items.map((booking) => (
            <li key={booking.id}>
              <label className="app-reassign__row">
                <input
                  type="checkbox"
                  checked={ticked.has(booking.id)}
                  onChange={() => toggle(booking.id)}
                />
                <span className="app-reassign__meta">
                  {formatDate(booking.date)} · {booking.account.name}
                </span>
                <span className="app-reassign__note">{booking.note ?? "–"}</span>
                <Amount
                  value={cents(booking.amount)}
                  kind={booking.kind === "income" ? "income" : "expense"}
                />
              </label>
            </li>
          ))}
        </ul>
      )}
      {list.data?.truncated && (
        <p className="text-small ff-muted app-hint">
          Es gibt mehr als {REASSIGN_MAX.toLocaleString("de-DE")} Buchungen. Bitte die Filter enger
          setzen; je Durchgang gehen höchstens so viele.
        </p>
      )}

      <CategoryPicker
        label="Umbuchen nach"
        groups={groups}
        value={targetId}
        onChange={(value) => {
          setTargetId(value);
          setPreview(undefined);
        }}
      />
      {preview && <PreviewFacts preview={preview} mode="reassign" />}
      <Alert message={message} />
      <div className="app-form__actions app-form__actions--end">
        <Button disabled={reassign.isPending} onClick={() => onDone()}>
          {onApplied ? "Schließen" : "Abbrechen"}
        </Button>
        {preview ? (
          <Button variant="primary" disabled={!canApply} onClick={() => reassign.mutate(false)}>
            {reassign.isPending ? "Bucht um …" : `${bookingCount(ticked.size)} umbuchen`}
          </Button>
        ) : (
          <Button disabled={!canApply} onClick={() => reassign.mutate(true)}>
            Vorschau
          </Button>
        )}
      </div>
    </div>
  );
}

// --- split -----------------------------------------------------------------------------------------------------------

const SPLIT_STEPS = [
  { step: 1, label: "Neue Kategorien" },
  { step: 2, label: "Umbuchen" },
  { step: 3, label: "Abschließen" },
] as const;

type NewRow = { name: string; costType: CostType };

/**
 * Split assistant (ADR-0004 rule 8): 1. name 2–5 new categories (subcategories under the same main category, or new
 * main categories when the source is a main category), 2. re-assign as often as needed, 3. archive the source, or
 * delete it if nothing is left in it. Can be left after any step; the new categories stay.
 */
export function SplitAssistant({
  located,
  trees,
  onDone,
}: {
  located: Located;
  trees: CategoryTrees;
  onDone: Done;
}) {
  const source = located.category;
  const main = located.main;
  const client = useQueryClient();
  const [step, setStep] = useState<1 | 2 | 3>(1);
  const [rows, setRows] = useState<NewRow[]>([
    { name: "", costType: source.costType ?? "variable" },
    { name: "", costType: source.costType ?? "variable" },
  ]);
  const [created, setCreated] = useState<Category[]>([]);
  const [error, setError] = useState<string>();
  const [status, setStatus] = useState<string>();
  const withCostType = main === undefined && source.kind === "expense";
  // A subcategory splits into siblings; a main category into new main categories
  const siblings = (main ? main.subcategories : trees[source.kind]).filter(
    (s) => !created.some((c) => c.id === s.id),
  );
  const remaining = useOwnBookings(source.id, NO_FILTERS);

  const create = useMutation({
    mutationFn: async () => {
      // After a partly failed round, the ones already created are kept, not created again
      const made: Category[] = [...created];
      const done = (name: string) =>
        made.some((c) => c.name.toLowerCase() === name.trim().toLowerCase());
      for (const row of rows.filter((r) => r.name.trim() !== "" && !done(r.name))) {
        made.push(
          await call<Category>(() =>
            api.POST("/categories", {
              body: {
                name: row.name.trim(),
                kind: source.kind,
                parentId: main?.id,
                costType: withCostType ? row.costType : undefined,
              },
            }),
          ),
        );
        setCreated([...made]);
      }
      return made;
    },
    onSettled: () => invalidateAfterRestructure(client),
    onSuccess: (made) => {
      setCreated(made);
      setStep(2);
    },
    onError: (failure) => setError(errorMessage(failure)),
  });

  const finish = useMutation({
    mutationFn: (how: "archive" | "delete") =>
      how === "delete"
        ? call<unknown>(() =>
            api.DELETE("/categories/{categoryId}", {
              params: { path: { categoryId: source.id } },
            }),
          ).then(() => `„${source.name}“ gelöscht.`)
        : call<Category>(() =>
            api.PATCH("/categories/{categoryId}", {
              params: { path: { categoryId: source.id } },
              body: { archived: true },
            }),
          ).then(() => `„${source.name}“ archiviert.`),
    onSuccess: async (text) => {
      await invalidateAfterRestructure(client);
      onDone(`Aufteilen abgeschlossen: ${text}`);
    },
    onError: (failure) => setError(errorMessage(failure)),
  });

  function submitNames(event: FormEvent) {
    event.preventDefault();
    if (create.isPending) return;
    const problem = splitNamesError(
      rows.map((r) => r.name),
      siblings,
    );
    setError(problem);
    if (!problem) create.mutate();
  }

  const left = remaining.data?.items.length ?? 0;
  const empty = remaining.data !== undefined && left === 0 && source.subcategories.length === 0;

  return (
    <div className="app-form app-split-assistant">
      <ol className="app-steps" aria-label="Schritte">
        {SPLIT_STEPS.map(({ step: n, label }) => {
          const state = n < step ? "done" : n === step ? "now" : undefined;
          return (
            <li
              key={n}
              className={state && `app-steps__${state}`}
              aria-current={n === step ? "step" : undefined}
            >
              <span className="app-steps__dot" aria-hidden="true">
                {state === "done" ? "✓" : n}
              </span>
              {label}
              {state === "done" && <span className="app-visually-hidden"> (erledigt)</span>}
            </li>
          );
        })}
      </ol>

      {step === 1 && (
        <form className="app-form" noValidate onSubmit={submitNames}>
          <p className="text-small ff-muted app-hint">
            {main
              ? `Die neuen Kategorien entstehen als Unterkategorien von „${main.name}“.`
              : "Die neuen Kategorien entstehen als Hauptkategorien."}{" "}
            Die alten Buchungen bleiben in „{source.name}“, bis du sie umbuchst.
          </p>
          {rows.map((row, index) => (
            <div key={index} className="app-split-assistant__row">
              <Field label={`Neue Kategorie ${index + 1}`}>
                {(control) => (
                  <Input
                    {...control}
                    autoComplete="off"
                    maxLength={60}
                    value={row.name}
                    onChange={(event) => {
                      const next = [...rows];
                      next[index] = { ...row, name: event.target.value };
                      setRows(next);
                      setError(undefined);
                    }}
                  />
                )}
              </Field>
              {withCostType && (
                <Segmented
                  label={`Kostenart ${index + 1}`}
                  options={COST_TYPES.map((type) => ({
                    value: type,
                    label: COST_TYPE_LABEL[type],
                  }))}
                  value={row.costType}
                  onChange={(costType) => {
                    const next = [...rows];
                    next[index] = { ...row, costType };
                    setRows(next);
                  }}
                />
              )}
            </div>
          ))}
          {rows.length < 5 && (
            <Button
              variant="ghost"
              onClick={() =>
                setRows([...rows, { name: "", costType: source.costType ?? "variable" }])
              }
            >
              + Weitere Kategorie
            </Button>
          )}
          <Alert message={error} />
          <div className="app-form__actions app-form__actions--end">
            <Button disabled={create.isPending} onClick={() => onDone()}>
              Abbrechen
            </Button>
            <Button type="submit" variant="primary" disabled={create.isPending}>
              {create.isPending ? "Legt an …" : "Anlegen und weiter"}
            </Button>
          </div>
        </form>
      )}

      {step === 2 && (
        <>
          {status && (
            <p className="app-status" role="status">
              {status}
            </p>
          )}
          <p className="text-body-strong">
            Noch {bookingCount(left)}
            {remaining.data?.truncated ? " und mehr" : ""} in „{source.name}“
          </p>
          <ReassignPanel
            source={source}
            trees={trees}
            targets={created}
            onApplied={setStatus}
            onDone={() => onDone(status)}
          />
          <div className="app-form__actions app-form__actions--end">
            <Button variant="primary" onClick={() => setStep(3)}>
              Weiter zu Schritt 3
            </Button>
          </div>
        </>
      )}

      {step === 3 && (
        <>
          <p>
            {empty
              ? `In „${source.name}“ ist nichts mehr. Ohne Daueraufträge und Finanzierungen lässt sie sich löschen.`
              : `In „${source.name}“ bleiben ${bookingCount(left)}. Archivieren blendet sie in der Erfassung aus, die Buchungen bleiben in allen Auswertungen.`}
          </p>
          <Alert message={error} />
          <div className="app-form__actions app-form__actions--end">
            <Button disabled={finish.isPending} onClick={() => setStep(2)}>
              Zurück
            </Button>
            {empty && (
              <Button
                variant="danger"
                disabled={finish.isPending}
                onClick={() => finish.mutate("delete")}
              >
                „{source.name}“ löschen
              </Button>
            )}
            <Button
              variant="primary"
              disabled={finish.isPending || source.archived}
              onClick={() => finish.mutate("archive")}
            >
              „{source.name}“ archivieren
            </Button>
          </div>
        </>
      )}
    </div>
  );
}
