package fun.endcore.escoins.util;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Utility for formatting numbers with configurable grouping separators and compact coin suffixes.
 */
public final class NumberFormatter {
    private static final long[] SUFFIX_VALUES = {
            1_000_000_000_000_000_000L,
            1_000_000_000_000_000L,
            1_000_000_000_000L,
            1_000_000_000L,
            1_000_000L,
            1_000L
    };
    private static final String[] SUFFIX_LABELS = {"qi", "q", "t", "b", "m", "k"};

    private static volatile String thousandsSeparator = ",";
    private static volatile int groupingSize = 3;

    private NumberFormatter() {}

    public static void configure(String separator, int size) {
        thousandsSeparator = (separator == null || separator.isEmpty()) ? "," : separator;
        groupingSize = size <= 0 ? 3 : size;
    }

    /**
     * Formats a long value with thousands separators.
     * Fast and thread-safe.
     *
     * @param value the long value
     * @return formatted string, e.g. "1,000,000"
     */
    public static String format(long value) {
        if (value == 0) {
            return "0";
        }
        boolean negative = value < 0;
        String raw = String.valueOf(negative ? -value : value);
        int len = raw.length();
        if (len <= groupingSize) {
            return negative ? "-" + raw : raw;
        }

        StringBuilder sb = new StringBuilder(len + (len / groupingSize) + (negative ? 1 : 0));
        if (negative) {
            sb.append('-');
        }

        int remainder = len % groupingSize;
        if (remainder > 0) {
            sb.append(raw, 0, remainder);
            if (len > remainder) {
                sb.append(thousandsSeparator);
            }
        }

        for (int i = remainder; i < len; i += groupingSize) {
            sb.append(raw, i, i + groupingSize);
            if (i + groupingSize < len) {
                sb.append(thousandsSeparator);
            }
        }

        return sb.toString();
    }

    /**
     * Formats coin balances into compact notation for values >= 1,000 (e.g., 100 -> "100",
     * 1000 -> "1k", 1100 -> "1.1k", 1010 -> "1.01k", 100000 -> "100k").
     * Uses exact integer math truncated to at most 2 decimal places without trailing zeros.
     *
     * @param value the coin amount
     * @return compact formatted string
     */
    public static String formatCoins(long value) {
        if (value == Long.MIN_VALUE) {
            return "-9.22qi";
        }
        boolean negative = value < 0;
        long abs = negative ? -value : value;
        if (abs < 1_000L) {
            return String.valueOf(value);
        }

        for (int i = 0; i < SUFFIX_VALUES.length; i++) {
            long unit = SUFFIX_VALUES[i];
            if (abs >= unit) {
                long whole = abs / unit;
                long hundredths = (abs % unit) / (unit / 100L);

                StringBuilder sb = new StringBuilder();
                if (negative) {
                    sb.append('-');
                }
                sb.append(whole);
                if (hundredths > 0) {
                    sb.append('.');
                    if (hundredths < 10) {
                        sb.append('0').append(hundredths);
                    } else if (hundredths % 10 == 0) {
                        sb.append(hundredths / 10);
                    } else {
                        sb.append(hundredths);
                    }
                }
                sb.append(SUFFIX_LABELS[i]);
                return sb.toString();
            }
        }
        return String.valueOf(value);
    }
}
