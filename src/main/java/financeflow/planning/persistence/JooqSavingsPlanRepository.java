package financeflow.planning.persistence;

import static financeflow.ledger.schema.Tables.SAVINGS_PLAN_ETF;

import financeflow.ledger.schema.tables.records.SavingsPlanEtfRecord;
import financeflow.planning.domain.EtfStatus;
import financeflow.planning.domain.SavingsPlanEtf;
import financeflow.planning.domain.SavingsPlanRepository;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * jOOQ adapter for {@link SavingsPlanRepository}. The status is stored as lower-case text. Name, ISIN and position
 * are unique with deferred constraints, so rows can be rewritten one by one and are checked at commit.
 */
@Repository
class JooqSavingsPlanRepository implements SavingsPlanRepository {

    private final DSLContext dsl;

    JooqSavingsPlanRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<SavingsPlanEtf> findAll() {
        return dsl.selectFrom(SAVINGS_PLAN_ETF)
                .orderBy(SAVINGS_PLAN_ETF.POSITION)
                .fetch(JooqSavingsPlanRepository::toDomain);
    }

    @Override
    public Set<Long> ids() {
        return dsl.select(SAVINGS_PLAN_ETF.ID).from(SAVINGS_PLAN_ETF).fetchSet(SAVINGS_PLAN_ETF.ID);
    }

    @Override
    public void replaceAll(List<SavingsPlanEtf> etfs) {
        List<Long> kept =
                etfs.stream().map(SavingsPlanEtf::id).filter(Objects::nonNull).toList();
        dsl.deleteFrom(SAVINGS_PLAN_ETF).where(SAVINGS_PLAN_ETF.ID.notIn(kept)).execute();
        for (int position = 0; position < etfs.size(); position++) {
            SavingsPlanEtf etf = etfs.get(position);
            if (etf.id() == null) {
                dsl.insertInto(SAVINGS_PLAN_ETF)
                        .set(SAVINGS_PLAN_ETF.NAME, etf.name())
                        .set(SAVINGS_PLAN_ETF.ISIN, etf.isin())
                        .set(SAVINGS_PLAN_ETF.STATUS, text(etf.status()))
                        .set(SAVINGS_PLAN_ETF.TARGET_PERMILLE, etf.targetPermille())
                        .set(SAVINGS_PLAN_ETF.POSITION, position)
                        .set(SAVINGS_PLAN_ETF.NOTE, etf.note())
                        .execute();
            } else {
                dsl.update(SAVINGS_PLAN_ETF)
                        .set(SAVINGS_PLAN_ETF.NAME, etf.name())
                        .set(SAVINGS_PLAN_ETF.ISIN, etf.isin())
                        .set(SAVINGS_PLAN_ETF.STATUS, text(etf.status()))
                        .set(SAVINGS_PLAN_ETF.TARGET_PERMILLE, etf.targetPermille())
                        .set(SAVINGS_PLAN_ETF.POSITION, position)
                        .set(SAVINGS_PLAN_ETF.NOTE, etf.note())
                        .where(SAVINGS_PLAN_ETF.ID.eq(etf.id()))
                        .execute();
            }
        }
    }

    private static SavingsPlanEtf toDomain(SavingsPlanEtfRecord r) {
        return new SavingsPlanEtf(
                r.getId(),
                r.getName(),
                r.getIsin(),
                EtfStatus.valueOf(r.getStatus().toUpperCase(Locale.ROOT)),
                r.getTargetPermille(),
                r.getNote());
    }

    private static String text(EtfStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }
}
