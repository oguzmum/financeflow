/** Stroke icons from the WP-18 screens (24×24, colored via currentColor; size and stroke come from the CSS). */
const PATHS = {
  overview: "M4 11 12 4l8 7v9h-5v-6H9v6H4z",
  bookings: "M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01",
  expenses: "M4 20V10M10 20V4M16 20v-7M22 20H2",
  income: "M3 17l6-6 4 4 8-8M15 7h6v6",
  accounts: "M3 7h16a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2zM3 7l12-3v3M16 13.5h.01",
  categories: "M3 12V4h8l10 10-8 8zM7.5 8h.01",
  migration: "M12 16V4M7 9l5-5 5 5M4 20h16",
  more: "M4 6h16M4 12h16M4 18h16",
  export: "M12 4v12M7 11l5 5 5-5M4 20h16",
  plus: "M12 5v14M5 12h14",
  close: "M6 6l12 12M18 6 6 18",
  chevron: "M9 6l6 6-6 6",
  savings: "M12 3v18M7 8h7.5a3.5 3.5 0 0 1 0 7H7",
  up: "M6 15l6-6 6 6",
  down: "M6 9l6 6 6-6",
  trash: "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13",
} as const;

export type IconName = keyof typeof PATHS;

/** Decorative by default; give the surrounding control the accessible name. */
export function Icon({ name, className }: { name: IconName; className?: string }) {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false" className={className}>
      <path d={PATHS[name]} />
    </svg>
  );
}
