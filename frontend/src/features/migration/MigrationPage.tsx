import { type FormEvent, useState } from "react";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type { ImportBatch, ImportProblem } from "../../api/types";
import {
  Amount,
  Button,
  ButtonLink,
  Card,
  ErrorState,
  Field,
  LoadingState,
  PageHeader,
} from "../../components";
import { formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { useCommitImport, useCurrentImport, useDiscardImport, useAnalyzeImport } from "./api";
import {
  PROBLEM_LABEL,
  STEPS,
  type Step,
  bookingCount,
  fileError,
  formatSize,
  hasExpired,
  linesExplained,
  splitProblems,
  stepOf,
  unmappedSummary,
} from "./model";

const number = (value: number) => value.toLocaleString("de-DE");

/** How many "other" problems are listed before "show all": a broken export can have thousands of bad lines. */
const PROBLEMS_SHOWN = 50;

/**
 * The one-time migration from Money Manager (WP-30, ADR-0008, FR-IMP-*): upload export + migration file, fix the
 * file until nothing is unmapped, check the preview (a rolled-back dry run), confirm. The step follows the server's
 * batch, so a reload lands on the same step.
 */
export function MigrationPage() {
  const current = useCurrentImport();
  const batch = current.data;
  const step = stepOf(batch);

  return (
    <div className="app-migration">
      <PageHeader title="Migration aus Money Manager" context="Einmalig vor dem Umstieg" />
      <Steps current={step} />
      {current.isPending ? (
        <LoadingState />
      ) : current.isError ? (
        <ErrorState title="Stand der Migration nicht geladen">
          {errorMessage(current.error)}
        </ErrorState>
      ) : step === 1 || !batch ? (
        <FilesStep expired={hasExpired(batch)} />
      ) : step === 2 ? (
        <BlockedStep batch={batch} />
      ) : step === 3 ? (
        <PreviewStep batch={batch} />
      ) : (
        <ResultStep batch={batch} />
      )}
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

function FilesStep({ expired }: { expired: boolean }) {
  const accounts = useAccounts();
  const notEmpty = (accounts.data?.length ?? 0) > 0;
  return (
    <div className="app-migration__columns">
      <div className="app-migration__main">
        {expired && (
          <p className="app-status" role="status">
            Der letzte Prüflauf ist nach einer Stunde ohne Bestätigung verfallen. Gespeichert wurde
            nichts. Bitte die Dateien erneut hochladen.
          </p>
        )}
        <Card title="Dateien wählen">
          <UploadForm submitLabel="Prüfen" />
          {accounts.data && (
            <p className={notEmpty ? "app-alert" : "app-migration__ok"}>
              {notEmpty
                ? "Es gibt schon Konten. Die Migration läuft nur in eine leere Datenbank: vorher zurücksetzen."
                : "Die Datenbank ist leer. Die Migration kann laufen."}
            </p>
          )}
        </Card>
      </div>
      <Card title="So läuft die Migration" className="app-migration__aside">
        <ol className="app-migration__how">
          <li>Export aus Money Manager und die Migrationsdatei hochladen.</li>
          <li>Fehlende Zuordnungen in die Datei übernehmen und neu hochladen.</li>
          <li>
            Vorschau prüfen: Sie ist ein Probelauf des echten Imports, der danach zurückgerollt
            wird.
          </li>
          <li>Ausführen. Alles wird in einem Schritt gespeichert oder gar nichts.</li>
        </ol>
        <p className="text-small ff-muted app-hint">
          Vor dem Umstieg lässt sich alles beliebig oft wiederholen: Datenbank zurücksetzen und neu
          starten.
        </p>
      </Card>
    </div>
  );
}

/** Both files and "check". Used on the first step and again for every corrected upload. */
function UploadForm({ submitLabel }: { submitLabel: string }) {
  const analyze = useAnalyzeImport();
  const [csv, setCsv] = useState<File>();
  const [yaml, setYaml] = useState<File>();
  const [errors, setErrors] = useState<{ csv?: string; yaml?: string }>({});

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const next = {
      csv: fileError(csv, "Der Export"),
      yaml: fileError(yaml, "Die Migrationsdatei"),
    };
    setErrors(next);
    if (next.csv || next.yaml || !csv || !yaml) return;
    analyze.mutate({ export: csv, migrationFile: yaml });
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
        help={csv && `${csv.name} · ${formatSize(csv.size)}`}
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

// --- 2. blocked ----------------------------------------------------------------------------------------------------

function BlockedStep({ batch }: { batch: ImportBatch }) {
  const { problems, unmappedYaml } = batch.preview;
  const { unmapped, other } = splitProblems(problems);
  const discard = useDiscardImport();
  const count = problems.length;

  return (
    <>
      <div className="app-migration__banner app-migration__banner--blocked" role="status">
        <strong>
          Blockiert: {number(count)} {count === 1 ? "Problem" : "Probleme"}
        </strong>
        <span>
          Es wurde nichts gespeichert. Datei oder Quelle korrigieren, dann neu hochladen. Ein
          blockierter Lauf lässt sich nicht an Ort und Stelle reparieren.
        </span>
      </div>

      <div className="app-migration__columns">
        {(unmapped.length > 0 || unmappedYaml) && (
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

      <Card title="Korrigiert? Neu hochladen">
        <p className="text-small ff-muted app-migration__reupload-hint">
          Beide Dateien neu wählen: Der Browser liest eine geänderte Datei nur bei erneuter Auswahl.
        </p>
        <UploadForm submitLabel="Erneut prüfen" />
      </Card>
      <div className="app-form__actions app-form__actions--end">
        <Button onClick={() => discard.mutate(batch.id)} disabled={discard.isPending}>
          Verwerfen
        </Button>
      </div>
    </>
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
          <caption className="app-visually-hidden">Konten nach der Migration</caption>
          <thead>
            <tr>
              <th scope="col">Konto nach der Migration</th>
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
                <td className={account.closedOn ? "ff-muted" : undefined}>{account.name}</td>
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
        Die Salden mit Money Manager vergleichen, bevor die Migration ausgeführt wird.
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
  return (
    <Card className="app-migration__result">
      <div className="app-migration__done">
        <span className="app-migration__check" aria-hidden="true">
          ✓
        </span>
        <h2 className="text-title">{number(bookingCount(p))} Buchungen importiert</h2>
      </div>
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
        <dt className="app-migration__totals-sep">
          Konten angelegt{closed > 0 && `, davon ${number(closed)} geschlossen`}
        </dt>
        <dd className="app-migration__totals-sep">{number(p.accounts.length)}</dd>
      </dl>
      <div className="app-form__actions">
        <ButtonLink variant="primary" to="/">
          Zur Übersicht
        </ButtonLink>
        <ButtonLink to="/konten">Kontensalden prüfen</ButtonLink>
      </div>
      <p className="text-small ff-muted app-hint">
        Ab jetzt ist FinanceFlow die Quelle. Eine zweite Migration geht nur nach Zurücksetzen der
        Datenbank.
      </p>
    </Card>
  );
}
