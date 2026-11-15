package financeflow.ledger;

import financeflow.ledger.domain.MasterDataRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only facts about the ledger as a whole. */
@Service
@Transactional(readOnly = true)
public class LedgerStatus {

    private final MasterDataRepository masterData;

    LedgerStatus(MasterDataRepository masterData) {
        this.masterData = masterData;
    }

    /** No accounts, categories or bookings: the precondition for the one-time migration (ADR-0008 §3). */
    public boolean isEmpty() {
        return masterData.isLedgerEmpty();
    }
}
