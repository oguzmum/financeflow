/**
 * Light/dark theme (WP-17): the tokens switch on `data-theme` on <html>. The app follows the system setting;
 * there is no in-app toggle in the MVP.
 */

const THEME_COLOR = { light: "#23488a", dark: "#181d24" } as const;

function apply(dark: boolean): void {
  const theme = dark ? "dark" : "light";
  document.documentElement.dataset.theme = theme;
  document.documentElement.style.colorScheme = theme;
  document.querySelector('meta[name="theme-color"]')?.setAttribute("content", THEME_COLOR[theme]);
}

/** Sets the theme from `prefers-color-scheme` and keeps it in sync. Returns a function that stops syncing. */
export function syncThemeWithSystem(): () => void {
  const query = window.matchMedia("(prefers-color-scheme: dark)");
  apply(query.matches);
  const onChange = (event: MediaQueryListEvent) => apply(event.matches);
  query.addEventListener("change", onChange);
  return () => query.removeEventListener("change", onChange);
}
