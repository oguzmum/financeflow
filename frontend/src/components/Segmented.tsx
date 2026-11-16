type Option<T extends string> = { value: T; label: string };

type SegmentedProps<T extends string> = {
  /** Accessible name of the group, e.g. "Bereich" or "Buchungsart". */
  label: string;
  options: readonly Option<T>[];
  value: T;
  onChange: (value: T) => void;
  /** Colors the pressed option by booking kind (`data-kind`), as in the capture kind switch. */
  colorByKind?: boolean;
  className?: string;
};

/** Segmented control (WP-17): toggle buttons with `aria-pressed`, exactly one pressed. */
export function Segmented<T extends string>({
  label,
  options,
  value,
  onChange,
  colorByKind,
  className,
}: SegmentedProps<T>) {
  return (
    <div
      className={["ff-seg", className].filter(Boolean).join(" ")}
      role="group"
      aria-label={label}
    >
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          className="ff-seg__opt"
          aria-pressed={option.value === value}
          data-kind={colorByKind ? option.value : undefined}
          onClick={() => onChange(option.value)}
        >
          {option.label}
        </button>
      ))}
    </div>
  );
}
