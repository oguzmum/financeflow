package financeflow.planning.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * International Securities Identification Number (ISO 6166): 2 letters country code, 9 letters or digits, 1 check
 * digit. The check digit is the Luhn check over the number with every letter replaced by its value (A = 10 … Z = 35).
 */
public final class Isin {

    private static final Pattern FORMAT = Pattern.compile("[A-Z]{2}[A-Z0-9]{9}[0-9]");

    private Isin() {}

    /** Upper case without spaces; blank → {@code null}. */
    public static String normalize(String isin) {
        if (isin == null || isin.isBlank()) {
            return null;
        }
        return isin.replace(" ", "").toUpperCase(Locale.ROOT);
    }

    /** Format and check digit; expects a normalized ISIN. */
    public static boolean isValid(String isin) {
        return isin != null && FORMAT.matcher(isin).matches() && luhnValid(expand(isin));
    }

    /** Letters as their two-digit values: {@code "US03…"} → {@code "302803…"}. */
    private static String expand(String isin) {
        StringBuilder digits = new StringBuilder();
        for (char c : isin.toCharArray()) {
            digits.append(Character.isDigit(c) ? c - '0' : c - 'A' + 10);
        }
        return digits.toString();
    }

    private static boolean luhnValid(String digits) {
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
