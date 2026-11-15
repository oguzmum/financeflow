package financeflow.migration.domain;

/** A subcategory in the target tree. Archived if it or its main category is archived (ADR-0004 rule 9). */
public record SubcategoryDef(String name, boolean archived) {}
