import { Card, Icon, PageHeader } from "../../components";
import { todayIso } from "../../lib/format";

/** Download URL on the same origin as the app (the API is served next to it). */
const apiUrl = (path: string) => new URL(`/api${path}`, window.location.href).href;

/**
 * Full data export (WP-38, FR-X-4): everything as JSON or as CSV files for Excel. Plain links: the browser downloads
 * the file itself, nothing goes through JavaScript. The format is described in docs/export/export-format.md.
 */
export function ExportPage() {
  const day = todayIso();
  return (
    <>
      <PageHeader title="Export" context="Alle Daten in offenen Formaten" />
      <div className="app-export">
        <Card title="Als CSV für Excel">
          <p className="ff-muted app-card-text">
            Eine ZIP-Datei mit Konten, Kategorien und Buchungen als drei CSV-Dateien: Semikolon
            getrennt, Beträge mit Komma, Datum als TT.MM.JJJJ.
          </p>
          <a
            className="ff-btn ff-btn--primary app-export__button"
            href={apiUrl("/export/csv")}
            download={`financeflow-export-${day}.zip`}
          >
            <Icon name="export" className="app-btn-icon" />
            CSV herunterladen
          </a>
        </Card>
        <Card title="Als JSON">
          <p className="ff-muted app-card-text">
            Eine Datei mit denselben Daten, Beträge in Cent. Für Skripte oder um die Daten in einer
            anderen Instanz wieder aufzubauen.
          </p>
          <a
            className="ff-btn ff-btn--secondary app-export__button"
            href={apiUrl("/export/json")}
            download={`financeflow-export-${day}.json`}
          >
            <Icon name="export" className="app-btn-icon" />
            JSON herunterladen
          </a>
        </Card>
      </div>
      <p className="text-small ff-muted app-footnote">
        Enthalten sind alle Konten (auch geschlossene), alle Kategorien (auch archivierte) und alle
        Buchungen mit ihren IDs. Nicht enthalten sind der Änderungsverlauf und die Herkunft aus der
        Migration. Der Export ersetzt die nächtliche Datensicherung nicht.
      </p>
    </>
  );
}
