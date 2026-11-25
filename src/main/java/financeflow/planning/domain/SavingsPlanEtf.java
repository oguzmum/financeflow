package financeflow.planning.domain;

/**
 * One ETF of the savings plan (FR-ETF-1). Its position is its index in the list.
 *
 * @param id {@code null} for an ETF that isn't stored yet
 * @param isin {@code null} if not known (e.g. a planned ETF)
 * @param targetPermille target share in ‰ (0-1000); 125 = 12,5 %
 * @param note {@code null} if none
 */
public record SavingsPlanEtf(Long id, String name, String isin, EtfStatus status, int targetPermille, String note) {

    public static final int NAME_MAX = 60;
    public static final int NOTE_MAX = 200;

    /** Name and note stripped, a blank ISIN or note becomes {@code null}, the ISIN upper case without spaces. */
    public SavingsPlanEtf normalized() {
        return new SavingsPlanEtf(
                id,
                name == null ? null : name.strip(),
                Isin.normalize(isin),
                status,
                targetPermille,
                note == null || note.isBlank() ? null : note.strip());
    }
}
