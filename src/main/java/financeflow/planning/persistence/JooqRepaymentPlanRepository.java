package financeflow.planning.persistence;

import static financeflow.ledger.schema.Tables.REPAYMENT_FUNDING;
import static financeflow.ledger.schema.Tables.REPAYMENT_PLAN;
import static financeflow.ledger.schema.Tables.REPAYMENT_SETTINGS;

import financeflow.ledger.schema.tables.records.RepaymentPlanRecord;
import financeflow.ledger.schema.tables.records.RepaymentSettingsRecord;
import financeflow.planning.domain.RepaymentFunding;
import financeflow.planning.domain.RepaymentPlan;
import financeflow.planning.domain.RepaymentPlanRepository;
import financeflow.planning.domain.RepaymentSettings;
import financeflow.shared.Money;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link RepaymentPlanRepository}. The scenario is stored as lower-case text. */
@Repository
class JooqRepaymentPlanRepository implements RepaymentPlanRepository {

    private static final short SETTINGS_ID = 1;

    private final DSLContext dsl;

    JooqRepaymentPlanRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<RepaymentSettings> settings() {
        return dsl.selectFrom(REPAYMENT_SETTINGS)
                .fetchOptional()
                .map(r -> new RepaymentSettings(
                        r.getMainAccountId(),
                        r.getMonthlyAmount() == null ? null : Money.ofCents(r.getMonthlyAmount()),
                        Money.ofCents(r.getBuffer()),
                        r.getFirstAccountId(),
                        r.getFirstMonth() == null ? null : YearMonth.from(r.getFirstMonth()),
                        r.getReserveAccountId(),
                        Money.ofCents(r.getReserveTarget()),
                        r.getSavingsAccountId(),
                        r.getDepotAccountId(),
                        Money.ofCents(r.getSavingsShare()),
                        Money.ofCents(r.getLivingCosts()),
                        r.getSpendingAccountId(),
                        r.getReturnPermille(),
                        r.getGainsTaxPermille(),
                        r.getSavingsPermille(),
                        r.getFeePermille(),
                        r.getLoanPermille(),
                        r.getLoanMonths()));
    }

    @Override
    public void saveSettings(RepaymentSettings s) {
        RepaymentSettingsRecord r = dsl.newRecord(REPAYMENT_SETTINGS);
        r.setId(SETTINGS_ID);
        r.setMainAccountId(s.mainAccountId());
        r.setMonthlyAmount(s.isAutomatic() ? null : s.monthlyAmount().cents());
        r.setBuffer(s.buffer().cents());
        r.setFirstAccountId(s.firstAccountId());
        r.setFirstMonth(s.firstMonth() == null ? null : s.firstMonth().atDay(1));
        r.setReserveAccountId(s.reserveAccountId());
        r.setReserveTarget(s.reserveTarget().cents());
        r.setSavingsAccountId(s.savingsAccountId());
        r.setDepotAccountId(s.depotAccountId());
        r.setSavingsShare(s.savingsShare().cents());
        r.setLivingCosts(s.livingCosts().cents());
        r.setSpendingAccountId(s.spendingAccountId());
        r.setReturnPermille(s.returnPermille());
        r.setGainsTaxPermille(s.gainsTaxPermille());
        r.setSavingsPermille(s.savingsPermille());
        r.setFeePermille(s.feePermille());
        r.setLoanPermille(s.loanPermille());
        r.setLoanMonths(s.loanMonths());
        dsl.insertInto(REPAYMENT_SETTINGS)
                .set(r)
                .onConflict(REPAYMENT_SETTINGS.ID)
                .doUpdate()
                .set(r)
                .execute();
    }

    @Override
    public List<RepaymentPlan> findAll() {
        return dsl.selectFrom(REPAYMENT_PLAN)
                .orderBy(REPAYMENT_PLAN.FINANCING_ID)
                .fetch(JooqRepaymentPlanRepository::toDomain);
    }

    @Override
    public Optional<RepaymentPlan> find(long financingId) {
        return dsl.selectFrom(REPAYMENT_PLAN)
                .where(REPAYMENT_PLAN.FINANCING_ID.eq(financingId))
                .fetchOptional(JooqRepaymentPlanRepository::toDomain);
    }

    @Override
    public void save(RepaymentPlan plan) {
        RepaymentPlan.Choice choice = plan.choice();
        RepaymentPlanRecord r = dsl.newRecord(REPAYMENT_PLAN);
        r.setFinancingId(plan.financingId());
        r.setScenario(plan.scenario().name().toLowerCase(Locale.ROOT));
        r.setSourceAccountId(choice.sourceAccountId());
        r.setOnceAmount(choice.onceAmount().cents());
        r.setOnceDate(choice.onceDate());
        r.setYearlyAmount(choice.yearlyAmount().cents());
        r.setSavingsMonthly(
                choice.savingsMonthly() == null ? null : choice.savingsMonthly().cents());
        dsl.insertInto(REPAYMENT_PLAN)
                .set(r)
                .onConflict(REPAYMENT_PLAN.FINANCING_ID)
                .doUpdate()
                .set(r)
                .execute();
    }

    @Override
    public void delete(long financingId) {
        dsl.deleteFrom(REPAYMENT_PLAN)
                .where(REPAYMENT_PLAN.FINANCING_ID.eq(financingId))
                .execute();
    }

    @Override
    public List<RepaymentFunding> fundings() {
        return dsl.selectFrom(REPAYMENT_FUNDING)
                .orderBy(REPAYMENT_FUNDING.FINANCING_ID)
                .fetch(r -> new RepaymentFunding(
                        r.getFinancingId(),
                        RepaymentFunding.Kind.valueOf(r.getKind().toUpperCase(Locale.ROOT)),
                        r.getAccountId()));
    }

    @Override
    public void saveFundings(List<RepaymentFunding> fundings) {
        dsl.deleteFrom(REPAYMENT_FUNDING).execute();
        for (RepaymentFunding funding : fundings) {
            dsl.insertInto(REPAYMENT_FUNDING)
                    .set(REPAYMENT_FUNDING.FINANCING_ID, funding.financingId())
                    .set(REPAYMENT_FUNDING.KIND, funding.kind().name().toLowerCase(Locale.ROOT))
                    .set(REPAYMENT_FUNDING.ACCOUNT_ID, funding.accountId())
                    .execute();
        }
    }

    private static RepaymentPlan toDomain(RepaymentPlanRecord r) {
        return new RepaymentPlan(
                r.getFinancingId(),
                RepaymentPlan.Scenario.valueOf(r.getScenario().toUpperCase(Locale.ROOT)),
                new RepaymentPlan.Choice(
                        r.getSourceAccountId(),
                        Money.ofCents(r.getOnceAmount()),
                        r.getOnceDate(),
                        Money.ofCents(r.getYearlyAmount()),
                        r.getSavingsMonthly() == null ? null : Money.ofCents(r.getSavingsMonthly())));
    }
}
