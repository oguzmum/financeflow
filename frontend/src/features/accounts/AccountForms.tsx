import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";
import { api } from "../../api/client";
import { ApiError, call, errorMessage } from "../../api/errors";
import { KEYS, invalidateAfterMasterDataChange } from "../../api/queries";
import type {
  Account,
  AccountCreate,
  AccountKind,
  AccountUpdate,
  BalanceCorrectionResult,
  Scope,
} from "../../api/types";
import { Amount, AmountInput, Button, Field, Input, Segmented, Select } from "../../components";
import { formatAmount, formatDate, todayIso } from "../../lib/format";
import { type Cents, cents, parseBalanceInput } from "../../lib/money";
import { newUuid } from "../../lib/uuid";
import {
  ACCOUNT_KINDS,
  ACCOUNT_KIND_LABEL,
  NAME_MAX,
  SCOPES,
  SCOPE_LABEL,
  correctionPreview,
  nameError,
} from "./model";

/** Every form here ends with `onDone`, optionally with a short German message for the page's status line. */
type Done = (message?: string) => void;

function Alert({ message }: { message?: string }) {
  if (!message) return null;
  return (
    <div className="app-alert" role="alert">
      {message}
    </div>
  );
}

// --- create and edit -------------------------------------------------------------------------------------------------

type AccountFormProps =
  | { mode: "create"; parent?: Account; onDone: Done }
  | { mode: "edit"; account: Account; hasSubs: boolean; onDone: Done };

/**
 * Create an account (top-level or sub-account of `parent`) or edit name, kind and scope. The scope of a sub-account
 * follows its parent and is not offered (ADR-0003 rule 2). Edit also deletes, which only works without history.
 */
export function AccountForm(props: AccountFormProps) {
  const client = useQueryClient();
  const existing = props.mode === "edit" ? props.account : undefined;
  const parent = props.mode === "create" ? props.parent : undefined;
  const isSub = existing ? existing.parentId !== undefined : parent !== undefined;

  const [name, setName] = useState(existing?.name ?? "");
  const [kind, setKind] = useState<AccountKind>(
    existing?.kind ?? (parent ? "savings" : "checking"),
  );
  const [scope, setScope] = useState<Scope>(existing?.scope ?? parent?.scope ?? "private");
  const [annualCosts, setAnnualCosts] = useState(existing?.annualCostsReserve ?? false);
  const [error, setError] = useState<string>();
  const [message, setMessage] = useState<string>();
  const [confirmDelete, setConfirmDelete] = useState(false);

  const fail = (failure: unknown) => {
    const field = failure instanceof ApiError ? failure.fieldErrors().name : undefined;
    setError(field);
    setMessage(errorMessage(failure));
    setConfirmDelete(false);
  };
  const finish = async (text: string) => {
    await invalidateAfterMasterDataChange(client);
    props.onDone(text);
  };

  const save = useMutation({
    mutationFn: (trimmed: string) => {
      if (!existing) {
        const body: AccountCreate = {
          name: trimmed,
          kind,
          scope,
          parentId: parent?.id,
          annualCostsReserve: annualCosts || undefined,
        };
        return call<Account>(() => api.POST("/accounts", { body }));
      }
      const body: AccountUpdate = {
        name: trimmed,
        kind,
        scope: isSub ? undefined : scope,
        annualCostsReserve: annualCosts,
      };
      return call<Account>(() =>
        api.PATCH("/accounts/{accountId}", { params: { path: { accountId: existing.id } }, body }),
      );
    },
    onSuccess: (account) =>
      finish(existing ? `„${account.name}“ gespeichert.` : `Konto „${account.name}“ angelegt.`),
    onError: fail,
  });
  const remove = useMutation({
    mutationFn: (account: Account) =>
      call<unknown>(() =>
        api.DELETE("/accounts/{accountId}", { params: { path: { accountId: account.id } } }),
      ),
    onSuccess: (_, account) => finish(`Konto „${account.name}“ gelöscht.`),
    onError: fail,
  });
  const busy = save.isPending || remove.isPending;

  function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    const problem = nameError(name);
    if (problem) {
      setError(problem);
      setMessage(undefined);
      return;
    }
    setError(undefined);
    setMessage(undefined);
    save.mutate(name.trim());
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <Field label="Name" error={error}>
        {(control) => (
          <Input
            {...control}
            required
            maxLength={NAME_MAX}
            autoComplete="off"
            value={name}
            onChange={(event) => {
              setName(event.target.value);
              setError(undefined);
            }}
          />
        )}
      </Field>
      <Field label="Kontoart">
        {(control) => (
          <Select
            {...control}
            value={kind}
            onChange={(event) => setKind(event.target.value as AccountKind)}
          >
            {ACCOUNT_KINDS.map((value) => (
              <option key={value} value={value}>
                {ACCOUNT_KIND_LABEL[value]}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {isSub ? (
        <p className="text-small ff-muted app-hint">
          Unterkonten gehören immer zum Bereich ihres Hauptkontos ({SCOPE_LABEL[scope]}).
        </p>
      ) : (
        <div className="ff-field">
          <span className="ff-field__label">Bereich</span>
          <Segmented
            label="Bereich"
            options={SCOPES.map((value) => ({ value, label: SCOPE_LABEL[value] }))}
            value={scope}
            onChange={setScope}
          />
          {existing && props.mode === "edit" && props.hasSubs && (
            <span className="ff-field__help">Die Unterkonten wechseln den Bereich mit.</span>
          )}
        </div>
      )}
      {(!existing?.closedOn || annualCosts) && (
        <div className="ff-field">
          <label className="app-check">
            <input
              type="checkbox"
              checked={annualCosts}
              onChange={(event) => setAnnualCosts(event.target.checked)}
            />
            Konto für jährliche Kosten
          </label>
          <span className="ff-field__help">
            Die Daueraufträge empfehlen nur für Überweisungen auf dieses Konto einen Betrag. Es kann
            nur ein Konto sein; ein anderes verliert die Markierung.
          </span>
        </div>
      )}
      {kind === "brokerage" && (
        <p className="text-small ff-muted app-hint">
          Der Saldo eines Depots ist das eingezahlte Geld, nicht der Kurswert.
        </p>
      )}
      <Alert message={message} />
      <div className="app-form__actions">
        {existing ? (
          <Button
            variant="danger"
            disabled={busy}
            onClick={() => (confirmDelete ? remove.mutate(existing) : setConfirmDelete(true))}
          >
            {confirmDelete ? "Wirklich löschen?" : "Löschen"}
          </Button>
        ) : (
          <span />
        )}
        <div className="app-form__actions-end">
          <Button disabled={busy} onClick={() => props.onDone()}>
            Abbrechen
          </Button>
          <Button type="submit" variant="primary" disabled={busy}>
            {save.isPending ? "Speichert …" : existing ? "Speichern" : "Anlegen"}
          </Button>
        </div>
      </div>
      {existing && (
        <p className="text-small ff-muted app-hint">
          Löschen geht nur bei Konten ohne Buchungen und ohne Unterkonten. Sonst das Konto
          schließen.
        </p>
      )}
    </form>
  );
}

// --- balance correction ----------------------------------------------------------------------------------------------

/** The account's balance on `date` (all bookings up to that day), from `GET /accounts?asOf=`. */
function useBalanceOn(accountId: number, date: string) {
  return useQuery({
    queryKey: [...KEYS.accounts, "asOf", date],
    queryFn: () =>
      call<Account[]>(() => api.GET("/accounts", { params: { query: { asOf: date } } })),
    enabled: date !== "",
    select: (accounts) => {
      const found = accounts.find((account) => account.id === accountId);
      return found ? cents(found.balance) : undefined;
    },
  });
}

/**
 * Sets the real balance on a date (FR-ACC-8, ADR-0003 rule 7): shows computed vs. real and the correction it would
 * book; a difference of 0 books nothing. One Idempotency-Key per opened form, kept across retries (QA-12).
 */
export function CorrectionForm({ account, onDone }: { account: Account; onDone: Done }) {
  const client = useQueryClient();
  const [key] = useState(newUuid);
  const [date, setDate] = useState(todayIso);
  const [real, setReal] = useState("");
  const [note, setNote] = useState("");
  const [errors, setErrors] = useState<{ date?: string; realBalance?: string }>({});
  const [message, setMessage] = useState<string>();

  const computed = useBalanceOn(account.id, date);
  const difference = computed.data === undefined ? null : correctionPreview(real, computed.data);

  const correct = useMutation({
    mutationFn: (realBalance: Cents) =>
      call<BalanceCorrectionResult>(() =>
        api.POST("/accounts/{accountId}/balance-corrections", {
          params: { path: { accountId: account.id }, header: { "Idempotency-Key": key } },
          body: { date, realBalance, note: note.trim() || undefined },
        }),
      ),
    onSuccess: async (result) => {
      await invalidateAfterMasterDataChange(client);
      onDone(
        result.booking
          ? `Saldokorrektur gebucht: ${formatAmount(signedCorrection(result.booking), "correction")}`
          : "Der Saldo stimmte schon, es wurde nichts gebucht.",
      );
    },
    onError: (failure) => {
      if (failure instanceof ApiError) setErrors(failure.fieldErrors());
      setMessage(
        failure instanceof ApiError && !failure.problem
          ? "Keine Verbindung zum Server. Einfach noch einmal speichern, es wird nichts doppelt gebucht."
          : errorMessage(failure),
      );
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (correct.isPending) return;
    const next: typeof errors = {};
    if (date === "") next.date = "Bitte ein Datum wählen.";
    const realBalance = parseBalanceInput(real);
    if (realBalance === null)
      next.realBalance = "Bitte einen Betrag wie 84,50 oder −12,00 eingeben.";
    setErrors(next);
    if (next.date || realBalance === null) {
      setMessage(undefined);
      return;
    }
    setMessage(undefined);
    correct.mutate(realBalance);
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <div className="app-figure">
        <span className="ff-muted">Saldo laut FinanceFlow</span>
        {computed.data === undefined ? (
          <span className="ff-muted">{computed.isError ? "nicht geladen" : "…"}</span>
        ) : (
          <Amount value={computed.data} className="app-figure__value" />
        )}
      </div>
      <Field
        label="Tatsächlicher Saldo"
        error={errors.realBalance}
        help="Zum Beispiel nach dem Zählen der Kasse oder laut Kontoauszug. Minus für ein überzogenes Konto."
      >
        {(control) => (
          <AmountInput
            {...control}
            value={real}
            placeholder="0,00"
            onChange={(event) => {
              setReal(event.target.value);
              setErrors((current) => ({ ...current, realBalance: undefined }));
            }}
          />
        )}
      </Field>
      <div className="app-pair">
        <Field label="Stichtag" error={errors.date}>
          {(control) => (
            <Input
              {...control}
              type="date"
              required
              value={date}
              onChange={(event) => setDate(event.target.value)}
            />
          )}
        </Field>
        <Field label="Notiz">
          {(control) => (
            <Input
              {...control}
              maxLength={200}
              autoComplete="off"
              value={note}
              onChange={(event) => setNote(event.target.value)}
            />
          )}
        </Field>
      </div>
      {difference !== null && (
        <div className="app-correction" aria-live="polite">
          {difference === 0 ? (
            <span>Stimmt schon, es wird nichts gebucht.</span>
          ) : (
            <>
              <span className="ff-kind ff-kind--correction app-correction__label">
                Saldokorrektur
              </span>
              <Amount value={difference} kind="correction" className="app-figure__value" />
            </>
          )}
        </div>
      )}
      <p className="text-small ff-muted app-hint">
        Zählt nicht als Ausgabe oder Einnahme.
        {date !== "" && date !== todayIso() && ` Gilt für den Saldo am ${formatDate(date)}.`}
      </p>
      <Alert message={message} />
      <div className="app-form__actions app-form__actions--end">
        <Button disabled={correct.isPending} onClick={() => onDone()}>
          Abbrechen
        </Button>
        <Button type="submit" variant="primary" disabled={correct.isPending}>
          {correct.isPending ? "Speichert …" : "Korrektur buchen"}
        </Button>
      </div>
    </form>
  );
}

function signedCorrection(booking: { amount: number; direction?: "increase" | "decrease" }): Cents {
  return cents(booking.direction === "decrease" ? -booking.amount : booking.amount);
}

// --- closing ---------------------------------------------------------------------------------------------------------

/**
 * Closes an account on a date (FR-ACC-0, one-way). The server checks balance 0 and no later bookings for the whole
 * group; its German message explains a refusal. Needs a second click, since it can't be undone.
 */
export function CloseForm({
  account,
  subs,
  onDone,
}: {
  account: Account;
  subs: readonly Account[];
  onDone: Done;
}) {
  const client = useQueryClient();
  const [date, setDate] = useState(todayIso);
  const [confirm, setConfirm] = useState(false);
  const [message, setMessage] = useState<string>();
  const [dateError, setDateError] = useState<string>();

  const close = useMutation({
    mutationFn: () =>
      call<Account>(() =>
        api.PUT("/accounts/{accountId}/closure", {
          params: { path: { accountId: account.id } },
          body: { closedOn: date },
        }),
      ),
    onSuccess: async () => {
      await invalidateAfterMasterDataChange(client);
      onDone(`„${account.name}“ zum ${formatDate(date)} geschlossen.`);
    },
    onError: (failure) => {
      setMessage(errorMessage(failure));
      setConfirm(false);
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (close.isPending) return;
    if (date === "") {
      setDateError("Bitte ein Datum wählen.");
      return;
    }
    if (!confirm) {
      setConfirm(true);
      return;
    }
    close.mutate();
  }

  const balance = cents(
    subs.length > 0 ? (account.groupBalance ?? account.balance) : account.balance,
  );

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <div className="app-figure">
        <span className="ff-muted">{subs.length > 0 ? "Gesamtsaldo heute" : "Saldo heute"}</span>
        <Amount value={balance} className="app-figure__value" />
      </div>
      <Field label="Geschlossen am" error={dateError}>
        {(control) => (
          <Input
            {...control}
            type="date"
            required
            value={date}
            onChange={(event) => {
              setDate(event.target.value);
              setDateError(undefined);
              setConfirm(false);
            }}
          />
        )}
      </Field>
      {subs.length > 0 && (
        <p className="text-small app-hint">
          Schließt auch {subs.length === 1 ? "das Unterkonto" : "die Unterkonten"}{" "}
          {subs.map((sub) => `„${sub.name}“`).join(", ")}.
        </p>
      )}
      <p className="text-small ff-muted app-hint">
        Geht nur bei Saldo 0,00 € und ohne Buchungen nach dem Datum. Geschlossene Konten fehlen in
        der Erfassung, ihre Buchungen zählen in allen Auswertungen weiter. Schließen lässt sich
        nicht rückgängig machen.
      </p>
      <Alert message={message} />
      <div className="app-form__actions app-form__actions--end">
        <Button disabled={close.isPending} onClick={() => onDone()}>
          Abbrechen
        </Button>
        <Button type="submit" variant="danger" disabled={close.isPending}>
          {close.isPending ? "Schließt …" : confirm ? "Wirklich schließen?" : "Konto schließen"}
        </Button>
      </div>
    </form>
  );
}
