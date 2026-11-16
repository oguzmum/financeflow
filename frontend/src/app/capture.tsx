import { createContext, type ReactNode, use, useMemo, useState } from "react";
import { Sheet } from "../components";

type CaptureControl = { openCapture: () => void };

const CaptureContext = createContext<CaptureControl | null>(null);

/** Opens the capture sheet from anywhere (sidebar button, FAB, empty states). */
export function useCapture(): CaptureControl {
  const control = use(CaptureContext);
  if (!control) throw new Error("useCapture outside of <CaptureProvider>");
  return control;
}

/** Owns the one capture sheet of the app. The form itself is WP-37. */
export function CaptureProvider({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false);
  const control = useMemo(() => ({ openCapture: () => setOpen(true) }), []);
  return (
    <CaptureContext value={control}>
      {children}
      <Sheet open={open} onClose={() => setOpen(false)} title="Buchung erfassen">
        <p className="ff-capture__hint">Das Erfassen kommt mit WP-37.</p>
      </Sheet>
    </CaptureContext>
  );
}
