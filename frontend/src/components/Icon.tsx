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
  standingOrders: "M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3",
  plus: "M12 5v14M5 12h14",
  close: "M6 6l12 12M18 6 6 18",
  chevron: "M9 6l6 6-6 6",
  statistics: "M12 3v9h9M21 12a9 9 0 1 1-9-9",
  projection: "M3 17l6-6 4 4 8-8M15 7h6v6M3 21h18",
  balances: "M3 3v18h18M7 15l3-4 4 2 5-7",
  wishlist: "M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z",
  link: "M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1",
  check: "M5 12l5 5 9-10",
  excluded: "M5 12l5 5 9-10M4 4l16 16",
  settings:
    "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM12 3v2.5M12 18.5V21M3 12h2.5M18.5 12H21M5.6 5.6l1.8 1.8M16.6 16.6l1.8 1.8M5.6 18.4l1.8-1.8M16.6 7.4l1.8-1.8",
  dots: "M5 12h.01M12 12h.01M19 12h.01",
  savings: "M12 3v18M7 8h7.5a3.5 3.5 0 0 1 0 7H7",
  up: "M6 15l6-6 6 6",
  down: "M6 9l6 6 6-6",
  trash: "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13",
  financing: "M4 4h16v16H4zM8 9h8M8 13h5M15 17h1",
  car: "M5 17h14M5 17v2M19 17v2M3 13l2-6h14l2 6v4H3zM7 14h.01M17 14h.01",
  depot: "M4 8h16v11H4zM9 8V5h6v3M4 13h16",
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
