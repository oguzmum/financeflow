import { useQuery } from "@tanstack/react-query";
import { api } from "../api/client";
import { call } from "../api/errors";
import type { BackupStatus } from "../api/types";
import { formatDateTime } from "../lib/format";

/** Backup state (ADR-0007 §5). Refetched every 5 minutes, so a page left open still notices a failed night. */
export function useBackupStatus() {
  return useQuery({
    queryKey: ["backup-status"],
    queryFn: () => call<BackupStatus>(() => api.GET("/system/backup")),
    refetchInterval: 5 * 60_000,
    staleTime: 60_000,
  });
}

/**
 * Warning on every page when the last verified backup is too old, the last run failed or the MacBook copy is too old
 * (ADR-0007 §5). Nothing when all is fine, when backups are off (development) or the status can't be loaded (the
 * shell already says when the server is unreachable).
 */
export function BackupBanner() {
  const status = useBackupStatus();
  if (status.data?.state !== "warning") return null;
  return (
    <section className="app-backup-banner" aria-labelledby="backup-banner-title">
      <h2 id="backup-banner-title" className="text-body-strong app-backup-banner__title">
        Datensicherung prüfen
      </h2>
      <ul className="app-backup-banner__list">
        {status.data.warnings.map((warning) => (
          <li key={warning}>{warning}</li>
        ))}
      </ul>
    </section>
  );
}

/** Details for the more page: last verified dump, last run, last MacBook copy. */
export function BackupDetails() {
  const status = useBackupStatus();
  if (!status.data || status.data.state === "off") return null;
  const { lastVerifiedAt, lastRunAt, lastRunOk, offsiteCopyAt } = status.data;
  const when = (value?: string) => (value ? formatDateTime(value) : "noch nie");
  return (
    <section className="app-more">
      <h2 className="text-label ff-muted app-more__title">Datensicherung</h2>
      <dl className="ff-card app-backup-details">
        <dt>Letzte geprüfte Sicherung</dt>
        <dd>{when(lastVerifiedAt)}</dd>
        <dt>Letzter Lauf</dt>
        <dd>
          {when(lastRunAt)}
          {lastRunAt && (lastRunOk ? ", erfolgreich" : ", fehlgeschlagen")}
        </dd>
        <dt>Kopie auf dem MacBook</dt>
        <dd>{when(offsiteCopyAt)}</dd>
      </dl>
    </section>
  );
}
