package financeflow.portfolio.domain;

import java.util.Locale;

/**
 * One position of a depot (ADR-0011 §1): an ETF, a stock, a bond. Its place in the depot's list is its index.
 *
 * @param id {@code null} for a position that isn't stored yet
 * @param isin {@code null} if not known
 * @param savingsPlanEtfId the linked ETF of the savings plan (WP-46), {@code null} if none
 * @param archived kept for the history, but no longer offered for new valuations
 */
public record Position(Long id, String name, String isin, Long savingsPlanEtfId, boolean archived) {

    public static final int NAME_MAX = 60;

    /** Name stripped; a blank ISIN becomes {@code null}, else upper case without spaces. */
    public Position normalized() {
        return new Position(id, name == null ? null : name.strip(), Isin.normalize(isin), savingsPlanEtfId, archived);
    }

    /** International Securities Identification Number: the same check as the savings plan's (WP-46). */
    public static final class Isin {

        private Isin() {}

        public static String normalize(String isin) {
            if (isin == null || isin.isBlank()) {
                return null;
            }
            return isin.replace(" ", "").toUpperCase(Locale.ROOT);
        }

        /** 2 letters, 9 letters or digits, 1 check digit (Luhn over the number with A = 10 … Z = 35). */
        public static boolean isValid(String isin) {
            if (isin == null || !isin.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]")) {
                return false;
            }
            StringBuilder digits = new StringBuilder();
            for (char c : isin.toCharArray()) {
                digits.append(Character.isDigit(c) ? c - '0' : c - 'A' + 10);
            }
            int sum = 0;
            boolean twice = false;
            for (int i = digits.length() - 1; i >= 0; i--) {
                int digit = digits.charAt(i) - '0';
                if (twice) {
                    digit *= 2;
                    if (digit > 9) {
                        digit -= 9;
                    }
                }
                sum += digit;
                twice = !twice;
            }
            return sum % 10 == 0;
        }
    }
}
