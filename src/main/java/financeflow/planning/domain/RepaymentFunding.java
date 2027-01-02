package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

/**
 * Where the money for a financing that is due in one sum comes from (ADR-0015 §4). Without one it is saved up on the
 * plan's savings account.
 *
 * @param accountId where it is saved up, or the account or depot whose money pays
 */
public record RepaymentFunding(long financingId, Kind kind, long accountId) {

    public RepaymentFunding {
        require(kind != null, "Es fehlt, woher das Geld kommt.");
    }

    public enum Kind {
        /** A monthly amount until it is due. */
        SAVE,
        /** Money that is already there; nothing is put aside. */
        EXISTING
    }
}
