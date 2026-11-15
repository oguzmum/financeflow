package financeflow.migration.moneymanager;

import financeflow.migration.domain.SourceReadResult;

/** Gives tests in other packages access to the package-private Money Manager reader. */
public final class MoneyManagerCsv {

    private MoneyManagerCsv() {}

    public static SourceReadResult read(byte[] content) {
        return new MoneyManagerCsvReader().read(content);
    }
}
