import { type FormEvent, useState } from "react";
import { errorMessage } from "../../api/errors";
import { useAccounts, useCategories } from "../../api/queries";
import type {
  Account,
  CategoryTrees,
  ImportBatch,
  ImportMappingChoices,
  ImportPreview,
  ImportProblem,
  ImportUnmappedAccount,
  ImportUnmappedCategory,
} from "../../api/types";
import {
  Amount,
  Button,
  ButtonLink,
  Card,
  ErrorState,
  Field,
  Input,
  KindBadge,
  LoadingState,
  PageHeader,
  Select,
  Tag,
} from "../../components";
import { formatDate, formatDateTime } from "../../lib/format";
import { cents } from "../../lib/money";
import {
  useAnalyzeImport,
  useChooseMappings,
  useCommitImport,
  useCurrentImport,
  useDiscardImport,
  useImportRuns,
  useStartOver,
} from "./api";
import {
  PROBLEM_LABEL,
  STEPS,
  type Step,
  bookingCount,
  fileError,
  formatSize,
  hasExpired,
  linesExplained,
  monthLabel,
  nextStart,
  runStatus,
  sourceLabel,
  splitProblems,
  stepOf,
  unmappedSummary,
} from "./model";
import { CaptureCard } from "./CaptureCard";

const number = (value: number) => value.toLocaleString("de-DE");

/** How many "other" problems are listed before "show all": a broken export can have thousands of bad lines. */
const PROBLEMS_SHOWN = 50;

/**
 * The Money Manager import (WP-30, WP-52, ADR-0008, ADR-0013, FR-IMP-*). First import into the empty database:
 * export + migration file. Afterwards month by month: export only, new names are mapped here, the file replaces its
 * period. The preview is a rolled-back dry run; the step follows the server's batch, so a reload lands on the same
 * step.
 */
export function MigrationPage() {
  const current = useCurrentImport();
  const accounts = useAccounts();
  const batch = current.data;
  const step = stepOf(batch);
  const first = batch?.preview.firstImport ?? (accounts.data ? accounts.data.length === 0 : false);

  return (
    <div className="app-migration">
      <PageHeader
        title="Import aus Money Manager"
        context={first ? "Erster Import: die ganze Historie" : "Monat für Monat"}
      />
      <Steps current={step} />
      {current.isPending || accounts.isPending ? (
        <LoadingState />
      ) : current.isError ? (
        <ErrorState title="Stand des Imports nicht geladen">
          {errorMessage(current.error)}
        </ErrorState>
      ) : step === 1 || !batch ? (
        <FilesStep expired={hasExpired(batch)} first={first} />
      ) : step === 2 ? (
        <BlockedStep batch={batch} />
      ) : step === 3 ? (
        <PreviewStep batch={batch} />
      ) : (
        <ResultStep batch={batch} />
      )}
      <CaptureCard />
    </div>
  );
}

function Steps({ current }: { current: Step }) {
  return (
    <ol className="app-steps" aria-label="Schritte">
      {STEPS.map(({ step, label }) => {
        const state = step < current ? "done" : step === current ? "now" : undefined;
        return (
          <li
            key={step}
            className={state && `app-steps__${state}`}
            aria-current={step === current ? "step" : undefined}
          >
            <span className="app-steps__dot" aria-hidden="true">
              {state === "done" ? "✓" : step}
            </span>
            {label}
            {state === "done" && <span className="app-visually-hidden"> (erledigt)</span>}
          </li>
        );
      })}
    </ol>
  );
}

// --- 1. files ------------------------------------------------------------------------------------------------------

function FilesStep({ expired, first }: { expired: boolean; first: boolean }) {
  return (
    <>
      {expired && (
        <p className="app-status" role="status">
          Der letzte Prüflauf ist nach einer Stunde ohne Bestätigung verfallen. Gespeichert wurde
          nichts. Bitte die Datei erneut hochladen.
        </p>
      )}
      <div className="app-migration__columns">
        <div className="app-migration__main">
          <Card title={first ? "Dateien wählen" : "Export wählen"}>
            <UploadForm submitLabel="Prüfen" first={first} />
            {first ? (
              <p className="app-migration__ok">
                Die Datenbank ist leer. Der erste Import übernimmt die ganze Historie.
              </p>
            ) : (
              <NextExportHint />
            )}
          </Card>
        </div>
        {first ? (
          <Card title="So läuft der erste Import" className="app-migration__aside">
            <ol className="app-migration__how">
              <li>Export der ganzen Historie und die Migrationsdatei hochladen.</li>
              <li>Fehlende Zuordnungen in die Datei übernehmen und neu hochladen.</li>
              <li>
                Vorschau prüfen: Sie ist ein Probelauf des echten Imports, der danach zurückgerollt
                wird.
              </li>
              <li>Ausführen. Alles wird in einem Schritt gespeichert oder gar nichts.</li>
            </ol>
            <p className="text-small ff-muted app-hint">
              Danach liegen die Zuordnungen in der Datenbank; jeder weitere Import braucht nur noch
              den Export.
            </p>
          </Card>
        ) : (
          <Card title="So läuft der Import" className="app-migration__aside">
            <ol className="app-migration__how">
              <li>
                In Money Manager ganze Monate exportieren. Der Dateiname enthält den Zeitraum und
                bleibt, wie er ist.
              </li>
              <li>Neue Konten oder Kategorien hier zuordnen.</li>
              <li>
                Vorschau prüfen: Alle Buchungen im Zeitraum werden durch die Zeilen der Datei
                ersetzt.
              </li>
              <li>Ausführen. Alles oder nichts.</li>
            </ol>
            <p className="text-small ff-muted app-hint">
              Ein Monat lässt sich jederzeit erneut importieren; er wird dann ersetzt.
            </p>
          </Card>
        )}
      </div>
      {!first && <RunsCard />}
    </>
  );
}

function NextExportHint() {
  const runs = useImportRuns();
  const next = runs.data && nextStart(runs.data);
  if (!next) return null;
  return (
    <p className="text-small ff-muted app-hint">
      Der nächste Export beginnt am 1. {next.month}
      {next.again && ": Dieser Monat war beim letzten Import unvollständig und wird ersetzt"}.
    </p>
  );
}

function RunsCard() {
  const runs = useImportRuns();
  if (runs.isPending) return null;
  if (runs.isError) {
    return (
      <ErrorState title="Bisherige Importe nicht geladen">{errorMessage(runs.error)}</ErrorState>
    );
  }
  if (runs.data.length === 0) return null;
  return (
    <Card title="Bisherige Importe" meta={number(runs.data.length)}>
      <div className="ff-table-wrap">
        <table className="ff-table">
          <caption className="app-visually-hidden">Bisherige Importe</caption>
          <thead>
            <tr>
              <th scope="col">Zeitraum</th>
              <th scope="col">Datei</th>
              <th scope="col" className="num">
                Buchungen
              </th>
              <th scope="col" className="num">
                Ersetzt
              </th>
              <th scope="col">Importiert am</th>
            </tr>
          </thead>
          <tbody>
            {runs.data.map((run) => {
              const status = runStatus(run);
              return (
                <tr key={run.id} className={status === "replaced" ? "ff-muted" : undefined}>
                  <td>
                    {formatDate(run.from)} – {formatDate(run.to)}{" "}
                    {run.incomplete && <Tag>unvollständig</Tag>}{" "}
                    {status === "partly" && <Tag>teilweise ersetzt</Tag>}
                    {status === "replaced" && <Tag>ersetzt</Tag>}
                  </td>
                  <td className="text-small app-migration__file">{run.fileName}</td>
                  <td className="num">{number(run.bookings)}</td>
                  <td className="num">{number(run.replaced)}</td>
                  <td>{formatDateTime(run.importedAt)}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </Card>
  );
}

/** Export (and for the first import the migration file) and "check". Also used for every corrected upload. */
function UploadForm({ submitLabel, first }: { submitLabel: string; first: boolean }) {
  const analyze = useAnalyzeImport();
  const [csv, setCsv] = useState<File>();
  const [yaml, setYaml] = useState<File>();
  const [errors, setErrors] = useState<{ csv?: string; yaml?: string }>({});

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const next = {
      csv: fileError(csv, "Der Export"),
      yaml: first ? fileError(yaml, "Die Migrationsdatei") : undefined,
    };
    setErrors(next);
    if (next.csv || next.yaml || !csv) return;
    analyze.mutate({ export: csv, migrationFile: first ? yaml : undefined });
  };

  const pick = (set: (file?: File) => void) => (event: React.ChangeEvent<HTMLInputElement>) => {
    set(event.target.files?.[0]);
    setErrors({});
    analyze.reset();
  };

  return (
    <form className="app-form" onSubmit={submit} noValidate>
      <Field
        label="Money-Manager-Export (CSV)"
        error={errors.csv}
        help={
          csv
            ? `${csv.name} · ${formatSize(csv.size)}`
            : "Den Dateinamen nicht ändern: Er enthält den Zeitraum (CASHBOOK_<von>~<bis>.csv)."
        }
      >
        {(control) => (
          <input
            {...control}
            className="ff-input app-file"
            type="file"
            accept=".csv,text/csv"
            onChange={pick(setCsv)}
          />
        )}
      </Field>
      {first && (
        <Field
          label="Migrationsdatei (YAML)"
          error={errors.yaml}
          help={
            yaml
              ? `${yaml.name} · ${formatSize(yaml.size)}`
              : "Die Datei wird von Hand gepflegt. Die App prüft sie nur und ändert sie nie."
          }
        >
          {(control) => (
            <input
              {...control}
              className="ff-input app-file"
              type="file"
              accept=".yaml,.yml"
              onChange={pick(setYaml)}
            />
          )}
        </Field>
      )}
      {analyze.isError && (
        <p className="app-alert" role="alert">
          {errorMessage(analyze.error)}
        </p>
      )}
      <div className="app-form__actions app-form__actions--end">
        <Button variant="primary" large type="submit" disabled={analyze.isPending}>
          {analyze.isPending ? "Wird geprüft …" : submitLabel}
        </Button>
      </div>
      {analyze.isPending && (
        <p className="text-small ff-muted app-hint" role="status">
          Der ganze Import läuft als Probelauf. Bei vielen Jahren dauert das einige Sekunden.
        </p>
      )}
    </form>
  );
}

function PeriodLine({ preview }: { preview: ImportPreview }) {
  const period = preview.period;
  if (!period) return null;
  return (
    <p className="app-migration__period">
      <span className="text-body-strong">
        Zeitraum {formatDate(period.from)} – {formatDate(period.to)}
      </span>{" "}
      {period.incomplete && <Tag>unvollständig</Tag>}
      <span className="text-small ff-muted"> · {period.fileName}</span>
      {period.incomplete && (
        <span className="text-small ff-muted app-migration__period-note">
          {monthLabel(period.to)} läuft noch. Der nächste Import muss mit diesem Monat beginnen und
          ersetzt ihn.
        </span>
      )}
    </p>
  );
}

// --- 2. blocked ----------------------------------------------------------------------------------------------------

function BlockedStep({ batch }: { batch: ImportBatch }) {
  const { problems, unmappedYaml, firstImport, unmappedAccounts, unmappedCategories } =
    batch.preview;
  const { unmapped, other } = splitProblems(problems);
  const discard = useDiscardImport();
  const count = problems.length;
  const mapHere = !firstImport && (unmappedAccounts.length > 0 || unmappedCategories.length > 0);

  return (
    <>
      <div className="app-migration__banner app-migration__banner--blocked" role="status">
        <strong>
          Blockiert: {number(count)} {count === 1 ? "Problem" : "Probleme"}
        </strong>
        <span>
          Es wurde nichts gespeichert.{" "}
          {mapHere
            ? "Fehlende Zuordnungen hier wählen; alles andere in Money Manager korrigieren und neu exportieren."
            : "Datei oder Quelle korrigieren, dann neu hochladen."}
        </span>
      </div>
      <PeriodLine preview={batch.preview} />

      {mapHere && (
        <MappingCard
          batchId={batch.id}
          accounts={unmappedAccounts}
          categories={unmappedCategories}
        />
      )}
      <div className="app-migration__columns">
        {firstImport && (unmapped.length > 0 || unmappedYaml) && (
          <Card title="Fehlende Zuordnungen" meta={unmappedSummary(unmapped)}>
            <UnmappedSnippet yaml={unmappedYaml} unmapped={unmapped} />
          </Card>
        )}
        {other.length > 0 && (
          <Card title="Weitere Probleme" meta={number(other.length)}>
            <ProblemList problems={other} />
          </Card>
        )}
      </div>
      <ChosenCard preview={batch.preview} />

      <Card title="Korrigiert? Neu hochladen">
        <p className="text-small ff-muted app-migration__reupload-hint">
          {firstImport ? "Beide Dateien" : "Den Export"} neu wählen: Der Browser liest eine
          geänderte Datei nur bei erneuter Auswahl.
        </p>
        <UploadForm submitLabel="Erneut prüfen" first={firstImport} />
      </Card>
      <div className="app-form__actions app-form__actions--end">
        <Button onClick={() => discard.mutate(batch.id)} disabled={discard.isPending}>
          Verwerfen
        </Button>
      </div>
    </>
  );
}

type AccountDraft =
  | { mode: "new"; name: string; kind: Account["kind"]; scope: Account["scope"] }
  | { mode: "existing"; accountId: string };

const KIND_OPTIONS: [Account["kind"], string][] = [
  ["checking", "Girokonto"],
  ["savings", "Sparkonto"],
  ["cash", "Bargeld"],
  ["brokerage", "Depot"],
];

/** Later imports (ADR-0013 §6): unmapped names onto existing accounts, new accounts or existing categories. */
function MappingCard({
  batchId,
  accounts,
  categories,
}: {
  batchId: string;
  accounts: ImportUnmappedAccount[];
  categories: ImportUnmappedCategory[];
}) {
  const choose = useChooseMappings();
  const ledgerAccounts = useAccounts();
  const tree = useCategories();
  const [accountDrafts, setAccountDrafts] = useState<Record<string, AccountDraft>>(() =>
    Object.fromEntries(
      accounts.map((a) => [
        a.sourceName,
        { mode: "new", name: a.sourceName, kind: "checking", scope: "private" },
      ]),
    ),
  );
  const [categoryDrafts, setCategoryDrafts] = useState<Record<string, string>>({});

  const openAccounts = (ledgerAccounts.data ?? []).filter((a) => !a.closedOn);
  const missing =
    accounts.some((a) => {
      const d = accountDrafts[a.sourceName];
      return !d || (d.mode === "new" ? !d.name.trim() : !d.accountId);
    }) || categories.some((c) => !categoryDrafts[sourceLabel(c.source)]);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const choices: ImportMappingChoices = {
      accounts: accounts.map((a) => {
        const d = accountDrafts[a.sourceName]!;
        return d.mode === "new"
          ? {
              sourceName: a.sourceName,
              newAccount: { name: d.name.trim(), kind: d.kind, scope: d.scope },
            }
          : { sourceName: a.sourceName, accountId: Number(d.accountId) };
      }),
      categories: categories.map((c) => ({
        source: c.source,
        categoryId: Number(categoryDrafts[sourceLabel(c.source)]),
      })),
    };
    choose.mutate({ id: batchId, choices });
  };

  const setAccount = (name: string, draft: AccountDraft) =>
    setAccountDrafts((all) => ({ ...all, [name]: draft }));

  return (
    <Card
      title="Neue Namen aus Money Manager zuordnen"
      meta={[
        accounts.length > 0 && `${accounts.length} ${accounts.length === 1 ? "Konto" : "Konten"}`,
        categories.length > 0 &&
          `${categories.length} ${categories.length === 1 ? "Kategorie" : "Kategorien"}`,
      ]
        .filter(Boolean)
        .join(", ")}
    >
      <form className="app-form app-migration__mapping" onSubmit={submit} noValidate>
        {accounts.map((a) => {
          const d = accountDrafts[a.sourceName]!;
          return (
            <fieldset key={a.sourceName} className="app-migration__map-row">
              <legend>
                Konto <span className="text-body-strong">{a.sourceName}</span>{" "}
                <span className="text-small ff-muted">
                  ({number(a.rows)} {a.rows === 1 ? "Zeile" : "Zeilen"})
                </span>
              </legend>
              <Field label="Zuordnen zu">
                {(control) => (
                  <Select
                    {...control}
                    value={d.mode === "new" ? "new" : d.accountId}
                    onChange={(e) =>
                      setAccount(
                        a.sourceName,
                        e.target.value === "new"
                          ? { mode: "new", name: a.sourceName, kind: "checking", scope: "private" }
                          : { mode: "existing", accountId: e.target.value },
                      )
                    }
                  >
                    <option value="new">Neues Konto anlegen</option>
                    {openAccounts.map((acc) => (
                      <option key={acc.id} value={String(acc.id)}>
                        {acc.name}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
              {d.mode === "new" && (
                <div className="app-migration__new-account">
                  <Field label="Name">
                    {(control) => (
                      <Input
                        {...control}
                        value={d.name}
                        maxLength={60}
                        onChange={(e) => setAccount(a.sourceName, { ...d, name: e.target.value })}
                      />
                    )}
                  </Field>
                  <Field label="Art">
                    {(control) => (
                      <Select
                        {...control}
                        value={d.kind}
                        onChange={(e) =>
                          setAccount(a.sourceName, {
                            ...d,
                            kind: e.target.value as Account["kind"],
                          })
                        }
                      >
                        {KIND_OPTIONS.map(([value, label]) => (
                          <option key={value} value={value}>
                            {label}
                          </option>
                        ))}
                      </Select>
                    )}
                  </Field>
                  <Field label="Bereich">
                    {(control) => (
                      <Select
                        {...control}
                        value={d.scope}
                        onChange={(e) =>
                          setAccount(a.sourceName, {
                            ...d,
                            scope: e.target.value as Account["scope"],
                          })
                        }
                      >
                        <option value="private">Privat</option>
                        <option value="business">Geschäftlich</option>
                      </Select>
                    )}
                  </Field>
                </div>
              )}
            </fieldset>
          );
        })}
        {categories.map((c) => {
          const key = sourceLabel(c.source);
          const options = categoryOptions(
            tree.data,
            c.source.type === "Income" ? "income" : "expense",
          );
          return (
            <fieldset key={key} className="app-migration__map-row">
              <legend>
                Kategorie <span className="text-body-strong">{key}</span>{" "}
                <span className="text-small ff-muted">
                  ({number(c.rows)} {c.rows === 1 ? "Zeile" : "Zeilen"})
                </span>
              </legend>
              <Field
                label="Zuordnen zu"
                help="Fehlt eine passende Kategorie? Erst unter Kategorien anlegen, dann hier wählen."
              >
                {(control) => (
                  <Select
                    {...control}
                    value={categoryDrafts[key] ?? ""}
                    onChange={(e) =>
                      setCategoryDrafts((all) => ({ ...all, [key]: e.target.value }))
                    }
                  >
                    <option value="">Bitte wählen …</option>
                    {options.map(([id, label]) => (
                      <option key={id} value={String(id)}>
                        {label}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
            </fieldset>
          );
        })}
        {choose.isError && (
          <p className="app-alert" role="alert">
            {errorMessage(choose.error)}
          </p>
        )}
        <div className="app-form__actions app-form__actions--end">
          <Button variant="primary" type="submit" disabled={missing || choose.isPending}>
            {choose.isPending ? "Wird geprüft …" : "Zuordnen und erneut prüfen"}
          </Button>
        </div>
        <p className="text-small ff-muted app-hint">
          Gespeichert werden die Zuordnungen und neuen Konten erst mit dem Import.
        </p>
      </form>
    </Card>
  );
}

/** Active categories of one kind as "Main" and "Main › Sub". */
function categoryOptions(
  tree: CategoryTrees | undefined,
  kind: "income" | "expense",
): [number, string][] {
  const result: [number, string][] = [];
  for (const main of tree?.[kind] ?? []) {
    if (main.archived) continue;
    result.push([main.id, main.name]);
    for (const sub of main.subcategories) {
      if (!sub.archived) result.push([sub.id, `${main.name} › ${sub.name}`]);
    }
  }
  return result;
}

function ChosenCard({ preview }: { preview: ImportPreview }) {
  if (preview.chosen.length === 0) return null;
  return (
    <Card title="Gewählte Zuordnungen" meta="werden mit dem Import gespeichert">
      <ul className="app-migration__chosen text-small">
        {preview.chosen.map((c) => (
          <li key={c.source}>
            <span>{c.source}</span> <span aria-hidden="true">→</span>
            <span className="app-visually-hidden"> wird zu </span>{" "}
            <span className="text-body-strong">{c.target}</span>{" "}
            {c.newAccount && <Tag>neues Konto</Tag>}
          </li>
        ))}
      </ul>
    </Card>
  );
}

function UnmappedSnippet({ yaml, unmapped }: { yaml: string; unmapped: ImportProblem[] }) {
  const [copied, setCopied] = useState<boolean>();
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(yaml);
      setCopied(true);
    } catch {
      setCopied(false); // plain HTTP on the LAN: no clipboard API outside localhost
    }
  };
  return (
    <div className="app-migration__snippet">
      {yaml && (
        <>
          <p className="app-hint">
            In die Migrationsdatei einfügen, jedes <code>TODO</code> ersetzen und neu hochladen.
          </p>
          <pre className="app-migration__yaml text-mono" tabIndex={0} aria-label="YAML-Snippet">
            {yaml}
          </pre>
          <div className="app-form__actions">
            <Button onClick={copy}>Snippet kopieren</Button>
            {copied === true && (
              <span className="text-small ff-muted" role="status">
                Kopiert.
              </span>
            )}
            {copied === false && (
              <span className="text-small ff-muted" role="status">
                Kopieren geht hier nicht. Bitte markieren und von Hand kopieren.
              </span>
            )}
          </div>
        </>
      )}
      <details>
        <summary className="text-small">Betroffene Namen ({number(unmapped.length)})</summary>
        <ul className="app-migration__names text-small">
          {unmapped.map((problem) => (
            <li key={problem.message}>{problem.message}</li>
          ))}
        </ul>
      </details>
    </div>
  );
}

function ProblemList({ problems }: { problems: ImportProblem[] }) {
  const [all, setAll] = useState(false);
  const shown = all ? problems : problems.slice(0, PROBLEMS_SHOWN);
  return (
    <>
      <ul className="app-migration__problems">
        {shown.map((problem, index) => (
          <li key={`${index}-${problem.lineNo ?? ""}`}>
            <div className="app-migration__problem-head">
              <span className="text-body-strong">{PROBLEM_LABEL[problem.type]}</span>
              {problem.lineNo != null && (
                <span className="text-small ff-muted">Zeile {number(problem.lineNo)}</span>
              )}
            </div>
            <span className="text-small app-migration__message">{problem.message}</span>
          </li>
        ))}
      </ul>
      {problems.length > shown.length && (
        <Button variant="ghost" onClick={() => setAll(true)}>
          Alle {number(problems.length)} anzeigen
        </Button>
      )}
    </>
  );
}

// --- 3. preview ----------------------------------------------------------------------------------------------------

function PreviewStep({ batch }: { batch: ImportBatch }) {
  const preview = batch.preview;
  const commit = useCommitImport();
  const discard = useDiscardImport();
  const bookings = bookingCount(preview);
  const busy = commit.isPending || discard.isPending;

  return (
    <>
      <div className="app-migration__banner app-migration__banner--ready" role="status">
        <strong>Bereit.</strong>
        <span>
          Keine Probleme. Der Probelauf wurde zurückgerollt, gespeichert ist noch nichts. Die
          Vorschau verfällt eine Stunde nach der letzten Aktion.
        </span>
      </div>
      <PeriodLine preview={preview} />

      {!preview.firstImport && <ReplacedCard preview={preview} />}
      <ChosenCard preview={preview} />

      <Card
        title="Zählung"
        meta={
          linesExplained(preview) ? "jede Zeile der Datei ist erklärt" : "Zählung geht nicht auf"
        }
      >
        <CountEquation batch={batch} />
      </Card>

      <div className="ff-table-wrap">
        <table className="ff-table">
          <caption className="app-visually-hidden">Konten nach dem Import</caption>
          <thead>
            <tr>
              <th scope="col">Konto nach dem Import</th>
              <th scope="col" className="num">
                Saldo
              </th>
              <th scope="col">Geschlossen am</th>
              <th scope="col" className="num">
                Saldo bei Schließung
              </th>
            </tr>
          </thead>
          <tbody>
            {preview.accounts.map((account) => (
              <tr key={account.name}>
                <td className={account.closedOn ? "ff-muted" : undefined}>
                  {account.name} {account.created && !preview.firstImport && <Tag>neu</Tag>}
                </td>
                <td className="num">
                  <Amount value={cents(account.balance)} />
                </td>
                <td className={account.closedOn ? undefined : "ff-muted"}>
                  {account.closedOn ? formatDate(account.closedOn) : "—"}
                </td>
                <td className="num">
                  {account.balanceAtClose != null ? (
                    <Amount value={cents(account.balanceAtClose)} />
                  ) : (
                    <span className="ff-muted">—</span>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-small ff-muted app-hint">
        Die Salden mit Money Manager vergleichen, bevor der Import ausgeführt wird.
      </p>

      {commit.isError && (
        <p className="app-alert" role="alert">
          {errorMessage(commit.error)}
        </p>
      )}
      <div className="app-form__actions app-form__actions--end">
        <Button onClick={() => discard.mutate(batch.id)} disabled={busy}>
          Verwerfen
        </Button>
        <Button variant="primary" large onClick={() => commit.mutate(batch.id)} disabled={busy}>
          {commit.isPending ? "Wird importiert …" : `${number(bookings)} Buchungen importieren`}
        </Button>
      </div>
    </>
  );
}

/** What a later import deletes first (ADR-0013 §4); bookings not from an import are listed (F7). */
function ReplacedCard({ preview }: { preview: ImportPreview }) {
  const replaced = preview.replaced;
  if (!replaced) return null;
  const total = replaced.imported + replaced.others.length;
  return (
    <Card title="Wird ersetzt" meta={`${formatDate(replaced.from)} – ${formatDate(replaced.to)}`}>
      {total === 0 ? (
        <p className="app-migration__ok">Im Zeitraum gibt es noch keine Buchungen.</p>
      ) : (
        <p>
          {number(total)} {total === 1 ? "Buchung" : "Buchungen"} im Zeitraum werden gelöscht und
          durch die Zeilen der Datei ersetzt: {number(replaced.imported)} aus früheren Importen
          {replaced.others.length > 0 && (
            <>
              , <strong>{number(replaced.others.length)} nicht aus einem Import</strong>
            </>
          )}
          .
        </p>
      )}
      {replaced.others.length > 0 && (
        <>
          <p className="app-alert">
            Diese Buchungen wurden in FinanceFlow erfasst oder erzeugt und gehen verloren. Money
            Manager ist die Quelle: Fehlen sie dort, bitte erst dort nachtragen.
          </p>
          <div className="ff-table-wrap">
            <table className="ff-table">
              <caption className="app-visually-hidden">
                Gelöschte Buchungen, die nicht aus einem Import stammen
              </caption>
              <thead>
                <tr>
                  <th scope="col">Datum</th>
                  <th scope="col">Art</th>
                  <th scope="col">Konto</th>
                  <th scope="col">Kategorie / Ziel</th>
                  <th scope="col">Notiz</th>
                  <th scope="col" className="num">
                    Betrag
                  </th>
                </tr>
              </thead>
              <tbody>
                {replaced.others.map((b, i) => (
                  <tr key={i}>
                    <td>{formatDate(b.date)}</td>
                    <td>
                      <KindBadge kind={b.kind} />
                    </td>
                    <td>{b.account}</td>
                    <td>{b.counterpart ?? "—"}</td>
                    <td>{b.note ?? ""}</td>
                    <td className="num">
                      <Amount value={cents(b.amount)} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
    </Card>
  );
}

function CountEquation({ batch }: { batch: ImportBatch }) {
  const p = batch.preview;
  const label =
    `${number(p.dataLines)} Datenzeilen gleich ${number(p.income)} Einnahmen plus ${number(p.expenses)} Ausgaben ` +
    `plus 2 mal ${number(p.transfers)} Umbuchungen plus ${number(p.corrections)} Saldokorrekturen ` +
    `plus ${number(p.ignored)} ignorierte Zeilen`;
  const terms: [string, string, string?][] = [
    [number(p.income), "Einnahmen", "income"],
    [number(p.expenses), "Ausgaben", "expense"],
    [`2 × ${number(p.transfers)}`, "Umbuchungen", "transfer"],
    [number(p.corrections), "Saldokorrekturen", "correction"],
    [number(p.ignored), "ignoriert"],
  ];
  return (
    <div className="app-equation" role="img" aria-label={label}>
      <div>
        <b>{number(p.dataLines)}</b>
        <span>Datenzeilen</span>
      </div>
      {terms.map(([value, name, kind], index) => (
        <span key={name} className="app-equation__term">
          <em aria-hidden="true">{index === 0 ? "=" : "+"}</em>
          <div>
            <b className={kind && `app-equation__${kind}`}>{value}</b>
            <span>{name}</span>
          </div>
        </span>
      ))}
    </div>
  );
}

// --- 4. result -----------------------------------------------------------------------------------------------------

function ResultStep({ batch }: { batch: ImportBatch }) {
  const commit = useCommitImport();
  const discard = useDiscardImport();
  const startOver = useStartOver();
  const p = batch.preview;

  if (batch.state === "committing") {
    return <LoadingState label="Wird importiert …" />;
  }

  if (batch.state === "failed") {
    const busy = commit.isPending || discard.isPending;
    return (
      <Card className="app-migration__result">
        <div className="app-migration__banner app-migration__banner--blocked" role="alert">
          <strong>Fehlgeschlagen. Nichts gespeichert.</strong>
          <span className="app-migration__message">{batch.failure}</span>
        </div>
        {commit.isError && (
          <p className="app-alert" role="alert">
            {errorMessage(commit.error)}
          </p>
        )}
        <div className="app-form__actions">
          <Button variant="primary" onClick={() => commit.mutate(batch.id)} disabled={busy}>
            {commit.isPending ? "Wird importiert …" : "Erneut versuchen"}
          </Button>
          <Button onClick={() => discard.mutate(batch.id)} disabled={busy}>
            Verwerfen
          </Button>
        </div>
        <p className="text-small ff-muted app-hint">
          Der Lauf bleibt erhalten, bis er verworfen wird, nach einer Stunde verfällt oder die App
          neu startet.
        </p>
      </Card>
    );
  }

  const closed = p.accounts.filter((account) => account.closedOn).length;
  const created = p.accounts.filter((account) => account.created).length;
  const replaced = p.replaced ? p.replaced.imported + p.replaced.others.length : 0;
  return (
    <Card className="app-migration__result">
      <div className="app-migration__done">
        <span className="app-migration__check" aria-hidden="true">
          ✓
        </span>
        <h2 className="text-title">{number(bookingCount(p))} Buchungen importiert</h2>
      </div>
      <PeriodLine preview={p} />
      <dl className="app-migration__totals">
        <dt>Einnahmen</dt>
        <dd>{number(p.income)}</dd>
        <dt>Ausgaben</dt>
        <dd>{number(p.expenses)}</dd>
        <dt>Umbuchungen</dt>
        <dd>{number(p.transfers)}</dd>
        <dt>Saldokorrekturen</dt>
        <dd>{number(p.corrections)}</dd>
        <dt>Ignorierte Zeilen (mit Begründung gespeichert)</dt>
        <dd>{number(p.ignored)}</dd>
        {p.firstImport ? (
          <>
            <dt className="app-migration__totals-sep">
              Konten angelegt{closed > 0 && `, davon ${number(closed)} geschlossen`}
            </dt>
            <dd className="app-migration__totals-sep">{number(p.accounts.length)}</dd>
          </>
        ) : (
          <>
            <dt className="app-migration__totals-sep">Ersetzte Buchungen</dt>
            <dd className="app-migration__totals-sep">{number(replaced)}</dd>
            <dt>Neue Konten</dt>
            <dd>{number(created)}</dd>
          </>
        )}
      </dl>
      <div className="app-form__actions">
        <ButtonLink variant="primary" to="/">
          Zur Übersicht
        </ButtonLink>
        <ButtonLink to="/konten">Kontensalden prüfen</ButtonLink>
        <Button onClick={startOver}>Weiteren Export importieren</Button>
      </div>
      <p className="text-small ff-muted app-hint">
        Der nächste Import braucht nur den Export aus Money Manager. Ein Monat lässt sich jederzeit
        erneut importieren; er wird dann ersetzt.
      </p>
    </Card>
  );
}
