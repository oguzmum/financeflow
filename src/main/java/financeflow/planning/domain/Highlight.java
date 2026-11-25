package financeflow.planning.domain;

/** How long an open wish has been on the list (FR-WL-2), by the two thresholds of the settings. */
public enum Highlight {
    NONE,
    /** age ≥ notice days: "lange" (subtle tag) */
    NOTICE,
    /** age ≥ long days: "sehr lange" (warning tag) */
    LONG
}
