import { type ReactNode, useEffect, useRef } from "react";
import { Icon } from "./Icon";

type SheetProps = {
  open: boolean;
  onClose: () => void;
  title: string;
  children: ReactNode;
};

/**
 * Modal sheet on a native <dialog>: bottom sheet on phones (capture, WP-18), centered panel on desktop.
 * Escape and a click on the backdrop close it; focus is trapped and restored by the browser.
 */
export function Sheet({ open, onClose, title, children }: SheetProps) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      dialog.showModal();
    } else if (!open && dialog.open) {
      dialog.close();
    }
  }, [open]);

  return (
    <dialog
      ref={ref}
      className="app-sheet"
      aria-label={title}
      onClose={onClose}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClick={(event) => {
        // A click on the dialog element itself is a click on the backdrop
        if (event.target === event.currentTarget) onClose();
      }}
    >
      {open && (
        <div className="ff-capture app-sheet__body">
          <div className="ff-capture__grab" aria-hidden="true" />
          <div className="app-sheet__head">
            <h2 className="text-heading app-sheet__title">{title}</h2>
            <button
              type="button"
              className="ff-btn ff-btn--ghost app-sheet__close"
              onClick={onClose}
            >
              <Icon name="close" />
              <span className="app-visually-hidden">Schließen</span>
            </button>
          </div>
          {children}
        </div>
      )}
    </dialog>
  );
}
