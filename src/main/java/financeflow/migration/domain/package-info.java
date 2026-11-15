/**
 * Migration domain (ADR-0008 §2, steps 2-8): pure logic on source rows, no Spring, no database. Source files come in
 * through the {@link financeflow.migration.domain.SourceReader} port.
 */
package financeflow.migration.domain;
