/**
 * The question "repay early, or keep the money?" (WP-56, ADR-0014): form parsing and labels. The comparison itself is
 * computed only by the server.
 */
import type { RepaymentComparisonInput, RepaymentVariantKind } from "../../api/types";
import { parseAmountInput, parseBalanceInput } from "../../lib/money";
import { parsePermille } from "../savings-plan/model";

export type RepaymentForm = {
  amount: string;
  date: string;
  saleTax: string;
  fee: string;
  returnRate: string;
  savingsRate: string;
  gainsTax: string;
};

export type RepaymentErrors = Partial<Record<keyof RepaymentForm, string>>;

/** General assumptions, not personal ones; 18,5 % = 26,375 % on 70 % of the gain of an equity fund. */
export function initialRepaymentForm(date: string): RepaymentForm {
  return {
    amount: "",
    date,
    saleTax: "0",
    fee: "1,0",
    returnRate: "5,0",
    savingsRate: "2,0",
    gainsTax: "18,5",
  };
}

export const VARIANT_LABEL: Record<RepaymentVariantKind, string> = {
  keep: "Angelegt lassen",
  savings: "Aufs Tagesgeld",
  repay: "Tilgen",
};

/** Checks the form; returns the request body or the field errors (German). */
export function validateRepaymentForm(
  form: RepaymentForm,
  today: string,
):
  | { input: RepaymentComparisonInput; errors?: undefined }
  | { input?: undefined; errors: RepaymentErrors } {
  const errors: RepaymentErrors = {};
  const amount = parseAmountInput(form.amount);
  if (amount === null) errors.amount = "Bitte einen Betrag größer 0 eingeben.";
  if (!form.date || form.date <= today) errors.date = "Bitte ein Datum nach heute wählen.";
  const saleTax = parseBalanceInput(form.saleTax);
  if (saleTax === null || saleTax < 0) errors.saleTax = "Bitte die Steuer eingeben, sonst 0.";
  else if (amount !== null && saleTax >= amount)
    errors.saleTax = "Die Steuer muss kleiner als der Betrag sein.";
  const fee = parsePermille(form.fee, 0, 100);
  if (fee === null) errors.fee = "0 bis 10 %, eine Nachkommastelle.";
  const returnRate = parsePermille(form.returnRate, -200, 200);
  if (returnRate === null) errors.returnRate = "−20 bis 20 %, eine Nachkommastelle.";
  const savingsRate = parsePermille(form.savingsRate, 0, 200);
  if (savingsRate === null) errors.savingsRate = "0 bis 20 %, eine Nachkommastelle.";
  const gainsTax = parsePermille(form.gainsTax, 0, 500);
  if (gainsTax === null) errors.gainsTax = "0 bis 50 %, eine Nachkommastelle.";

  if (Object.keys(errors).length > 0) return { errors };
  return {
    input: {
      amount: amount!,
      date: form.date,
      saleTax: saleTax!,
      feePermille: fee!,
      returnPermille: returnRate!,
      savingsPermille: savingsRate!,
      gainsTaxPermille: gainsTax!,
    },
  };
}
