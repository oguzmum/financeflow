package financeflow.ledger.persistence;

import static financeflow.ledger.schema.Tables.CAPTURE_SETTING;

import financeflow.ledger.domain.CaptureState;
import financeflow.ledger.domain.CaptureStateRepository;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link CaptureStateRepository}; the migration creates the one row. */
@Repository
class JooqCaptureStateRepository implements CaptureStateRepository {

    private final DSLContext dsl;

    JooqCaptureStateRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public CaptureState load() {
        var row = dsl.selectFrom(CAPTURE_SETTING).fetchSingle();
        return row.getEnabled() ? CaptureState.onSince(row.getEnabledSince()) : CaptureState.off();
    }

    @Override
    public void save(CaptureState state) {
        dsl.update(CAPTURE_SETTING)
                .set(CAPTURE_SETTING.ENABLED, state.enabled())
                .set(CAPTURE_SETTING.ENABLED_SINCE, state.enabledSince())
                .set(CAPTURE_SETTING.UPDATED_AT, OffsetDateTime.now())
                .execute();
    }
}
