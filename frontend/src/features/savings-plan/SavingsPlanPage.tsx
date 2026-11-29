import { useState } from "react";
import { useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import type { SavingsPlan } from "../../api/types";
import { Button, Card, ErrorState, Icon, LoadingState, PageHeader } from "../../components";
import { formatDate } from "../../lib/format";
import { formatCents, parseAmountInput, parseBalanceInput } from "../../lib/money";
import type { Cents } from "../../lib/money";
import { useDebounced } from "../../lib/useDebounced";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { AllocationEditor, AllocationView, NoEtfs, RateField } from "./AllocationSection";
import { CompoundChart, CompoundInputs, CompoundTable } from "./CompoundSection";
import { useAllocation, useCompound, useSavingsPlan } from "./api";
import {
  DEFAULT_RETURN_PERMILLE,
  MAX_RETURN_PERMILLE,
  MIN_RETURN_PERMILLE,
  PARAM,
  TOTAL_PERMILLE,
  centsInput,
  parseCentsParam,
  parsePermille,
  parseRatesParam,
  parseReturnParam,
  permilleInput,
} from "./model";

const TITLE = "Sparplan";

/**
 * Savings plan (WP-46, FR-ETF-1…3): the ETF list with target shares and € per month, and the compound interest
 * calculator. Only the list is stored; rate, start capital, return and the compared rates live in the URL.
 */
export function SavingsPlanPage() {
  const plan = useSavingsPlan();
  const header = (
    <PageHeader
      title={TITLE}
      context="Ziel-Aufteilung der ETFs · € pro Monat und Zinseszins werden bei jedem Aufruf berechnet"
    />
  );
  if (plan.error) {
    return (
      <>
        {header}
        <ErrorState title="Sparplan nicht geladen">{errorMessage(plan.error)}</ErrorState>
      </>
    );
  }
  if (!plan.data) {
    return (
      <>
        {header}
        <LoadingState />
      </>
    );
  }
  return (
    <>
      {header}
      <SavingsPlanContent plan={plan.data} />
    </>
  );
}

function plural(n: number, one: string, many: string) {
  return `${n} ${n === 1 ? one : many}`;
}

function rateSource(plan: SavingsPlan): string {
  const sources = plan.savingsRateSources;
  if (sources.length === 0) return "kein monatlicher Dauerauftrag aufs Depot";
  const parts = sources.map((s) => formatCents(s.amount as Cents)).join(" + ");
  return `aus ${plural(sources.length, "Dauerauftrag", "Daueraufträgen")} aufs Depot${sources.length > 1 ? ` (${parts})` : ""}`;
}

function SavingsPlanContent({ plan }: { plan: SavingsPlan }) {
  const wide = useMediaQuery("(min-width: 900px)");
  const [params, setParams] = useSearchParams();
  const setParam = (key: string, value: string | null) => {
    const next = new URLSearchParams(params);
    if (value === null) next.delete(key);
    else next.set(key, value);
    setParams(next, { replace: true });
  };

  // --- savings rate: URL override, else the standing orders ----------------------------------------------------
  const defaultRate = (plan.savingsRateDefault ?? null) as Cents | null;
  const override = parseCentsParam(params.get(PARAM.rate));
  const rate = override ?? defaultRate;
  const [rateText, setRateText] = useState(rate === null ? "" : centsInput(rate));
  const [rateError, setRateError] = useState<string>();
  const onRateText = (text: string) => {
    setRateText(text);
    if (text.trim() === "") {
      setRateError(undefined);
      setParam(PARAM.rate, null);
      return;
    }
    const value = parseAmountInput(text);
    setRateError(value === null ? "Bitte einen Betrag über 0 eingeben." : undefined);
    if (value !== null) setParam(PARAM.rate, value === defaultRate ? null : String(value));
  };
  const resetRate = () => {
    setRateText(defaultRate === null ? "" : centsInput(defaultRate));
    setRateError(undefined);
    setParam(PARAM.rate, null);
  };
  const debouncedRate = useDebounced(rate);

  // --- list and allocation ----------------------------------------------------------------------------------------
  const [editing, setEditing] = useState<"no" | "edit" | "new">("no");
  const atHundred = plan.etfs.length > 0 && plan.sumPermille === TOTAL_PERMILLE;
  const allocation = useAllocation(debouncedRate, atHundred && editing === "no");

  // --- compound interest ------------------------------------------------------------------------------------------
  const startDefault = plan.startCapitalDefault as Cents;
  const start = parseCentsParam(params.get(PARAM.start)) ?? startDefault;
  const [startText, setStartText] = useState(centsInput(start));
  const [startError, setStartError] = useState<string>();
  const onStartText = (text: string) => {
    setStartText(text);
    const value = parseBalanceInput(text);
    const ok = value !== null && value >= 0;
    setStartError(ok ? undefined : "Bitte einen Betrag ab 0 eingeben.");
    if (ok) setParam(PARAM.start, value === startDefault ? null : String(value));
  };

  const returnPermille = parseReturnParam(params.get(PARAM.return)) ?? DEFAULT_RETURN_PERMILLE;
  const [returnText, setReturnText] = useState(permilleInput(returnPermille));
  const [returnError, setReturnError] = useState<string>();
  const onReturnText = (text: string) => {
    setReturnText(text);
    const value = parsePermille(text, MIN_RETURN_PERMILLE, MAX_RETURN_PERMILLE);
    setReturnError(
      value === null ? "−10,0 bis 20,0 % mit höchstens einer Nachkommastelle" : undefined,
    );
    if (value !== null)
      setParam(PARAM.return, value === DEFAULT_RETURN_PERMILLE ? null : String(value));
  };

  const rates = parseRatesParam(params.get(PARAM.rates)) ?? (rate !== null ? [rate] : []);
  const onRates = (next: Cents[]) => setParam(PARAM.rates, next.length ? next.join(",") : null);
  const compoundInput = useDebounced({ start, returnPermille, rates: rates.join(",") });
  const compound = useCompound(
    compoundInput.start,
    compoundInput.returnPermille,
    compoundInput.rates ? compoundInput.rates.split(",").map(Number) : [],
  );

  const ignored = plan.ignoredNonMonthlyOrders;

  return (
    <div className="app-sp">
      <Card className="app-sp-card">
        <div className="app-sp-head">
          <h2 className="ff-card__title">ETF-Aufteilung</h2>
          {editing === "no" && plan.etfs.length > 0 && (
            <Button onClick={() => setEditing("edit")}>
              <Icon name="categories" className="app-btn-icon" /> Aufteilung bearbeiten
            </Button>
          )}
        </div>
        {editing === "no" && (
          <RateField
            text={rateText}
            onText={onRateText}
            error={rateError}
            help={override !== null ? "überschrieben" : rateSource(plan)}
            overwritten={override !== null}
            onReset={resetRate}
          />
        )}
        {editing === "no" && ignored > 0 && (
          <p className="text-small ff-muted app-footnote">
            {plural(ignored, "nicht-monatlicher Dauerauftrag", "nicht-monatliche Daueraufträge")}{" "}
            aufs Depot nicht eingerechnet
          </p>
        )}
        {editing !== "no" ? (
          <AllocationEditor
            plan={plan}
            startWithNew={editing === "new"}
            onDone={() => setEditing("no")}
          />
        ) : plan.etfs.length === 0 ? (
          <NoEtfs onAdd={() => setEditing("new")} />
        ) : (
          <AllocationView
            plan={plan}
            allocation={atHundred && rate !== null ? allocation.data : undefined}
            rate={rate}
            wide={wide}
          />
        )}
        {allocation.error && <p className="app-alert">{errorMessage(allocation.error)}</p>}
      </Card>

      <Card className="app-sp-card">
        <h2 className="ff-card__title">Zinseszins</h2>
        <CompoundInputs
          startText={startText}
          onStartText={onStartText}
          startError={startError}
          startHelp={
            plan.startCapitalAsOf
              ? `Kurswert vom ${formatDate(plan.startCapitalAsOf).slice(0, 6)}, fortgeschrieben`
              : "gebuchter Stand, ohne Kursentwicklung"
          }
          returnText={returnText}
          onReturnText={onReturnText}
          returnError={returnError}
          rates={rates}
          currentRate={rate}
          onRates={onRates}
        />
        {rates.length === 0 ? (
          <p className="ff-muted app-footnote">Füge eine monatliche Rate hinzu, um zu rechnen.</p>
        ) : compound.error ? (
          <p className="app-alert" role="alert">
            {errorMessage(compound.error)}
          </p>
        ) : compound.data ? (
          <>
            <CompoundTable data={compound.data} wide={wide} />
            <CompoundChart data={compound.data} />
          </>
        ) : (
          <LoadingState label="Rechnet …" />
        )}
        <p className="text-small ff-muted app-footnote">
          Annahme: konstante Rendite, Einzahlung am Monatsende, ohne Steuern, Kosten und Inflation.
        </p>
      </Card>
    </div>
  );
}
