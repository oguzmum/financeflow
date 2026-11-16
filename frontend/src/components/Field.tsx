import { type ComponentProps, type ReactNode, useId } from "react";

type FieldProps = {
  label: string;
  /** Help text below the field; replaced by `error` when there is one. */
  help?: ReactNode;
  error?: string;
  className?: string;
  /** Receives the ids to wire label and description to the control. */
  children: (control: {
    id: string;
    "aria-describedby"?: string;
    "aria-invalid"?: true;
  }) => ReactNode;
};

/** Labelled form field (WP-17) with help text or a field error (`ff-field--error`). */
export function Field({ label, help, error, className, children }: FieldProps) {
  const id = useId();
  const helpId = `${id}-help`;
  const message = error ?? help;
  const classes = ["ff-field", error && "ff-field--error", className].filter(Boolean).join(" ");
  return (
    <div className={classes}>
      <label className="ff-field__label" htmlFor={id}>
        {label}
      </label>
      {children({
        id,
        "aria-describedby": message ? helpId : undefined,
        "aria-invalid": error ? true : undefined,
      })}
      {message && (
        <span id={helpId} className="ff-field__help" role={error ? "alert" : undefined}>
          {message}
        </span>
      )}
    </div>
  );
}

export function Input({ className, ...props }: ComponentProps<"input">) {
  return <input className={["ff-input", className].filter(Boolean).join(" ")} {...props} />;
}

export function Select({ className, ...props }: ComponentProps<"select">) {
  return <select className={["ff-input", className].filter(Boolean).join(" ")} {...props} />;
}

/**
 * Amount input: text, not `type=number` (German comma, no spinner), decimal keypad on phones.
 * Parse the text with `parseAmountInput` (lib/money); this component never converts.
 */
export function AmountInput({ className, ...props }: Omit<ComponentProps<"input">, "type">) {
  return (
    <div className="ff-input-wrap">
      <input
        type="text"
        inputMode="decimal"
        autoComplete="off"
        className={["ff-input", "ff-input--amount", className].filter(Boolean).join(" ")}
        {...props}
      />
      <span className="ff-input-wrap__suffix" aria-hidden="true">
        €
      </span>
    </div>
  );
}
