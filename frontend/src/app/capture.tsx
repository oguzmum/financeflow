import { createContext, type ReactNode, use, useEffect, useMemo, useState } from "react";
import type { Booking } from "../api/types";
import { KIND_LABEL, Sheet } from "../components";
import { CaptureForm } from "../features/bookings/CaptureForm";
import { formatAmount } from "../lib/format";
import { cents } from "../lib/money";

type CaptureControl = { openCapture: () => void };

const CaptureContext = createContext<CaptureControl | null>(null);

/** Opens the capture sheet from anywhere (sidebar button, FAB, empty states). */
export function useCapture(): CaptureControl {
  const control = use(CaptureContext);
  if (!control) throw new Error("useCapture outside of <CaptureProvider>");
  return control;
}

const NOTICE_MS = 4000;

/** Owns the one capture sheet of the app and the "saved" notice after it closes. */
export function CaptureProvider({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false);
  // Each opening mounts a fresh form (and with it a fresh capture key)
  const [session, setSession] = useState(0);
  const [notice, setNotice] = useState<string>();
  const control = useMemo(
    () => ({
      openCapture: () => {
        setSession((n) => n + 1);
        setOpen(true);
      },
    }),
    [],
  );

  useEffect(() => {
    if (!notice) return;
    const timer = setTimeout(() => setNotice(undefined), NOTICE_MS);
    return () => clearTimeout(timer);
  }, [notice]);

  function saved(booking: Booking) {
    setOpen(false);
    setNotice(
      `${KIND_LABEL[booking.kind]} gespeichert: ${formatAmount(cents(booking.amount), booking.kind)}`,
    );
  }

  return (
    <CaptureContext value={control}>
      {children}
      <Sheet open={open} onClose={() => setOpen(false)} title="Buchung erfassen">
        <CaptureForm key={session} onSaved={saved} />
      </Sheet>
      <div className="app-toast-region" role="status" aria-live="polite">
        {notice && <div className="app-toast">{notice}</div>}
      </div>
    </CaptureContext>
  );
}
